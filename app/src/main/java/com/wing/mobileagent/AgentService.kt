package com.wing.mobileagent

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.wing.mobileagent.config.ServingSettings
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.server.HttpAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.net.BindException

class AgentService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var adapter: HttpAdapter? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification())
        if (adapter != null) return START_STICKY

        val runtime = (application as MobileAgentApp).runtime
        val newAdapter = HttpAdapter(
            assets,
            runtime,
            runtime.workspace,
            runtime.permissions,
            ServingSettings(this).token,
        )
        adapter = newAdapter
        scope.launch {
            try {
                newAdapter.start()
            } catch (_: BindException) {
                // 端口已被占用时保持服务存活，界面仍指向已运行的本地服务
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        adapter?.stop()
        adapter = null
        scope.cancel()
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): android.app.Notification {
        createChannel()
        val token = ServingSettings(this).token
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(getString(R.string.service_notification_title))
            .setContentText(getString(R.string.service_notification_text))
            .setStyle(NotificationCompat.BigTextStyle().bigText(tr("运行时令牌: $token", "Runtime token: $token")))
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "agent_service"
        private const val NOTIFICATION_ID = 1
    }
}
