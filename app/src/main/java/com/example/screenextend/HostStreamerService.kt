package com.example.screenextend

import android.app.*
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.IBinder
import kotlinx.coroutines.*
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

class HostStreamerService : Service() {
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var encoder: MediaCodec? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()

        val resultCode = intent?.getIntExtra("RESULT_CODE", Activity.RESULT_CANCELED) ?: return START_NOT_STICKY
        val data = intent.getParcelableExtra<Intent>("DATA") ?: return START_NOT_STICKY
        val targetIp = intent.getStringExtra("TARGET_IP") ?: return START_NOT_STICKY
        val targetPort = intent.getIntExtra("TARGET_PORT", 5000)
        val width = intent.getIntExtra("WIDTH", 1920)
        val height = intent.getIntExtra("HEIGHT", 1200)
        val isExtendMode = intent.getBooleanExtra("EXTEND_MODE", false)
        val appToLaunch = intent.getStringExtra("LAUNCH_PKG")

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = projectionManager.getMediaProjection(resultCode, data)

        startStreaming(targetIp, targetPort, width, height, isExtendMode, appToLaunch)
        return START_STICKY
    }

    private fun startStreaming(
        ip: String, port: Int, width: Int, height: Int, extendMode: Boolean, appToLaunch: String?
    ) {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 12_000_000) // 12 Mbps dla wysokiej ostrości
            setInteger(MediaFormat.KEY_FRAME_RATE, 60)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_LATENCY, 1) // Tryb niskich opóźnień
        }

        encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
            configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
        val inputSurface = encoder!!.createInputSurface()
        encoder!!.start()

        val flags = if (extendMode) {
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
        } else {
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR
        }

        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "ScreenExtendDisplay", width, height, 280, flags, inputSurface, null, null
        )

        val virtualDisplayId = virtualDisplay?.display?.displayId ?: 0
        RemoteTouchService.activeDisplayId = virtualDisplayId

        // Jeśli wybrano tryb rozszerzenia i podano pakiet aplikacji, uruchom ją na tablecie
        if (extendMode && !appToLaunch.isNullOrBlank()) {
            packageManager.getLaunchIntentForPackage(appToLaunch)?.let { launchIntent ->
                val options = ActivityOptions.makeBasic().apply {
                    launchDisplayId = virtualDisplayId
                }
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launchIntent, options.toBundle())
            }
        }

        // Pętla wysyłania zakodowanych ramek NAL po UDP
        scope.launch {
            val socket = DatagramSocket()
            val address = InetAddress.getByName(ip)
            val bufferInfo = MediaCodec.BufferInfo()
            val maxPacketSize = 1400 // Bezpieczne MTU bez fragmentacji IP

            while (isActive) {
                val outIndex = encoder?.dequeueOutputBuffer(bufferInfo, 10_000) ?: -1
                if (outIndex >= 0) {
                    val encodedData = encoder?.getOutputBuffer(outIndex)
                    if (encodedData != null && bufferInfo.size > 0) {
                        val bytes = ByteArray(bufferInfo.size)
                        encodedData.get(bytes)

                        // Proste dzielenie większych klatek na chunki UDP (4B frameId + 2B chunkIdx + 2B totalChunks)
                        val totalChunks = (bytes.size + maxPacketSize - 1) / maxPacketSize
                        val frameId = (System.nanoTime() and 0xFFFFFFFF).toInt()

                        for (chunkIdx in 0 until totalChunks) {
                            val offset = chunkIdx * maxPacketSize
                            val len = minOf(maxPacketSize, bytes.size - offset)
                            val packetData = ByteArray(8 + len)
                            packetData[0] = (frameId shr 24).toByte()
                            packetData[1] = (frameId shr 16).toByte()
                            packetData[2] = (frameId shr 8).toByte()
                            packetData[3] = frameId.toByte()
                            packetData[4] = (chunkIdx shr 8).toByte()
                            packetData[5] = chunkIdx.toByte()
                            packetData[6] = (totalChunks shr 8).toByte()
                            packetData[7] = totalChunks.toByte()
                            System.arraycopy(bytes, offset, packetData, 8, len)

                            socket.send(DatagramPacket(packetData, packetData.size, address, port))
                        }
                    }
                    encoder?.releaseOutputBuffer(outIndex, false)
                }
            }
        }
    }

    private fun startForegroundNotification() {
        val channelId = "screen_extend_channel"
        val channel = NotificationChannel(channelId, "ScreenExtend Stream", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val notification = Notification.Builder(this, channelId)
            .setContentTitle("ScreenExtend aktywny")
            .setContentText("Przesyłanie obrazu na zewnętrzny ekran...")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
        startForeground(1, notification)
    }

    override fun onDestroy() {
        scope.cancel()
        virtualDisplay?.release()
        encoder?.stop()
        encoder?.release()
        mediaProjection?.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
