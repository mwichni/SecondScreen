package com.example.screenextend

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Bundle
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

class ClientReceiverActivity : AppCompatActivity(), SurfaceHolder.Callback {
    private lateinit var surfaceView: SurfaceView
    private var decoder: MediaCodec? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val discoveryManager by lazy { DiscoveryManager(this) }
    private var senderAddress: InetAddress? = null

    private val videoPort = 5000
    private val touchPort = 5001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        surfaceView = SurfaceView(this)
        surfaceView.holder.addCallback(this)
        setContentView(surfaceView)

        val metrics = resources.displayMetrics
        discoveryManager.registerReceiver(videoPort, metrics.widthPixels, metrics.heightPixels) {}

        // Przesyłanie dotyku z tabletu z powrotem na telefon
        surfaceView.setOnTouchListener { _, event ->
            val host = senderAddress ?: return@setOnTouchListener true
            if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_UP) {
                val msg = "${event.action}:${event.x}:${event.y}".toByteArray()
                scope.launch {
                    DatagramSocket().use { sock ->
                        sock.send(DatagramPacket(msg, msg.size, host, touchPort))
                    }
                }
            }
            true
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val metrics = resources.displayMetrics
        val format = MediaFormat.createVideoFormat(
            MediaFormat.MIMETYPE_VIDEO_AVC, metrics.widthPixels, metrics.heightPixels
        ).apply {
            setInteger(MediaFormat.KEY_LOW_LATENCY, 1) // Sprzętowe niskie opóźnienie (Snapdragon 870)
        }

        decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
            configure(format, holder.surface, null, 0)
            start()
        }

        startReceiving()
    }

    private fun startReceiving() {
        scope.launch {
            val socket = DatagramSocket(videoPort)
            val buf = ByteArray(1500)
            val frameBuffer = ByteArrayOutputStream()
            var currentFrameId = -1

            while (isActive) {
                val packet = DatagramPacket(buf, buf.size)
                socket.receive(packet)
                senderAddress = packet.address

                if (packet.length <= 8) continue
                val data = packet.data
                val frameId = ((data[0].toInt() and 0xFF) shl 24) or
                              ((data[1].toInt() and 0xFF) shl 16) or
                              ((data[2].toInt() and 0xFF) shl 8) or
                              (data[3].toInt() and 0xFF)
                val chunkIdx = ((data[4].toInt() and 0xFF) shl 8) or (data[5].toInt() and 0xFF)
                val totalChunks = ((data[6].toInt() and 0xFF) shl 8) or (data[7].toInt() and 0xFF)

                if (frameId != currentFrameId) {
                    frameBuffer.reset()
                    currentFrameId = frameId
                }
                frameBuffer.write(data, 8, packet.length - 8)

                if (chunkIdx == totalChunks - 1) {
                    val completeFrame = frameBuffer.toByteArray()
                    feedDecoder(completeFrame)
                }
            }
        }
    }

    private fun feedDecoder(frame: ByteArray) {
        val dec = decoder ?: return
        val inIndex = dec.dequeueInputBuffer(5_000)
        if (inIndex >= 0) {
            val inputBuffer = dec.getInputBuffer(inIndex)
            inputBuffer?.clear()
            inputBuffer?.put(frame)
            dec.queueInputBuffer(inIndex, 0, frame.size, System.nanoTime() / 1000, 0)
        }

        val info = MediaCodec.BufferInfo()
        var outIndex = dec.dequeueOutputBuffer(info, 0)
        while (outIndex >= 0) {
            dec.releaseOutputBuffer(outIndex, true) // true = natychmiastowe renderowanie na Surface
            outIndex = dec.dequeueOutputBuffer(info, 0)
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        scope.cancel()
        decoder?.stop()
        decoder?.release()
    }
}
