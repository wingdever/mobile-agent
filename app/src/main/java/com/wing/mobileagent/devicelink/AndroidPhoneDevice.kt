package com.wing.mobileagent.devicelink

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.provider.CalendarContract
import com.wing.mobileagent.R
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/** [PhoneDevice] on Android. */
class AndroidPhoneDevice(context: Context) : PhoneDevice {
    private val context = context.applicationContext
    private val ids = AtomicInteger(2000)

    companion object {
        const val CHANNEL_ID = "device_link_notify"
        /** Permissions each capability needs; clipboard writes need none. */
        val PERMISSIONS: Map<String, List<String>> = mapOf(
            PhoneCommands.NOTIFY to if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList(),
            PhoneCommands.CLIPBOARD to emptyList(),
            PhoneCommands.LOCATION to listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION),
            PhoneCommands.CALENDAR to listOf(Manifest.permission.READ_CALENDAR),
        )
        private const val FIX_TIMEOUT_MS = 15_000L
    }

    private fun granted(permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    // Location: coarse is enough; fine is asked for but not required.
    override fun permitted(capability: String): Boolean = when (capability) {
        PhoneCommands.LOCATION -> granted(Manifest.permission.ACCESS_COARSE_LOCATION)
        else -> PERMISSIONS[capability].orEmpty().all(::granted)
    }

    override fun notify(title: String, text: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Desktop agent", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val open = launch?.let {
            android.app.PendingIntent.getActivity(context, 0, it, android.app.PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .apply { open?.let(::setContentIntent) }
            .build()
        manager.notify(ids.incrementAndGet(), notification)
    }

    override fun setClipboard(text: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("Desktop agent", text))
    }

    override suspend fun location(): JsonObject? {
        val manager = context.getSystemService(LocationManager::class.java)
        val providers = manager.getProviders(true)
        val fresh = if (Build.VERSION.SDK_INT >= 30) {
            val provider = listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).firstOrNull { it in providers }
            provider?.let { p ->
                withTimeoutOrNull(FIX_TIMEOUT_MS) {
                    suspendCancellableCoroutine<Location?> { cont ->
                        val cancel = android.os.CancellationSignal()
                        cont.invokeOnCancellation { cancel.cancel() }
                        try {
                            manager.getCurrentLocation(p, cancel, context.mainExecutor) { cont.resume(it) }
                        } catch (e: SecurityException) {
                            cont.resume(null)
                        }
                    }
                }
            }
        } else null
        // No fresh fix (older Android, or the app is not in use): the newest one Android kept.
        val fix = fresh ?: providers.mapNotNull { p ->
            try { manager.getLastKnownLocation(p) } catch (e: SecurityException) { null }
        }.maxByOrNull { it.time } ?: return null
        return buildJsonObject {
            put("lat", fix.latitude)
            put("lon", fix.longitude)
            if (fix.hasAccuracy()) put("accuracyM", fix.accuracy.toDouble())
            put("time", fix.time)
            put("provider", fix.provider ?: "")
            put("fresh", fresh != null)
        }
    }

    override fun calendar(from: Long, to: Long, limit: Int): JsonArray {
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from)
            ContentUris.appendId(it, to)
        }.build()
        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
        )
        return buildJsonArray {
            context.contentResolver.query(uri, projection, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
                var n = 0
                while (c.moveToNext() && n < limit) {
                    add(buildJsonObject {
                        put("title", c.getString(0).orEmpty())
                        put("start", c.getLong(1))
                        put("end", c.getLong(2))
                        put("allDay", c.getInt(3) == 1)
                        c.getString(4)?.takeIf { it.isNotBlank() }?.let { put("location", it) }
                        put("calendar", c.getString(5).orEmpty())
                    })
                    n += 1
                }
            }
        }
    }
}
