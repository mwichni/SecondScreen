package com.example.screenextend

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.*
import java.net.DatagramPacket
import java.net.DatagramSocket

class RemoteTouchService : AccessibilityService() {
    companion object {
        var activeDisplayId: Int = 0
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onServiceConnected() {
        super.onServiceConnected()
        scope.launch {
            val socket = DatagramSocket(5001)
            val buf = ByteArray(256)
            while (isActive) {
                val packet = DatagramPacket(buf, buf.size)
                socket.receive(packet)
                val parts = String(packet.data, 0, packet.length).split(":")
                if (parts.size == 3) {
                    val x = parts[1].toFloatOrNull() ?: continue
                    val y = parts[2].toFloatOrNull() ?: continue
                    injectTap(x, y)
                }
            }
        }
    }

    private fun injectTap(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 50)
        val gesture = GestureDescription.Builder()
            .setDisplayId(activeDisplayId)
            .addStroke(stroke)
            .build()
        dispatchGesture(gesture, null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
