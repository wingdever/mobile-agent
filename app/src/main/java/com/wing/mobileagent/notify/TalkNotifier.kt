package com.wing.mobileagent.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.wing.mobileagent.MainActivity
import com.wing.mobileagent.R
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.trust.ContactStore
import com.wing.mobileagent.trust.DirectChat
import com.wing.mobileagent.trust.Groups

/**
 * System notifications for Talk while the app is closed (ledger/plans/relay.md
 * §7.3): one per conversation with what is unread, updated in place; one per
 * join request to a group I own. Tapping opens the conversation. Nothing is
 * shown while the app is in front; there Talk updates in real time instead.
 */
class TalkNotifier(
    private val context: Context,
    private val settings: NotifySettings,
    private val chat: DirectChat,
    private val groups: Groups,
    private val contacts: ContactStore,
    private val myId: () -> String?,
) {
    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun allowed(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Posts what is new since the last time; returns how many notifications went up. */
    suspend fun postNew(): Int {
        if (!settings.enabled || !allowed()) return 0
        channels()
        var n = 0
        if (settings.direct) {
            for (id in chat.contactIds()) {
                val unread = chat.messages(id, 50).filter { !it.mine && !it.read }
                val last = unread.lastOrNull() ?: continue
                val key = "dm:$id"
                if (settings.lastNotified(key) == last.msgId) continue
                val name = contacts.get(id)?.let { it.petname ?: it.nickname } ?: continue
                show(key, DIRECT, name, unread.takeLast(5).map { it.text }, unread.size)
                settings.setLastNotified(key, last.msgId)
                n++
            }
        }
        for (g in groups.list()) {
            if (g.unread == 0 || settings.isMuted(g.slotId)) continue
            val posting = g.role == Groups.OWNER || g.role == Groups.MEMBER
            if (if (posting) !settings.groups else !settings.readOnlyGroups) continue
            val me = myId()
            val posts = groups.posts(g.slotId, minOf(g.unread, 50)).filter { it.fromId != me }
            val last = posts.lastOrNull() ?: continue
            val key = "group:${g.slotId}"
            if (settings.lastNotified(key) == last.msgId) continue
            show(key, GROUPS, g.name, posts.takeLast(5).map { it.authorName + ": " + it.text }, g.unread)
            settings.setLastNotified(key, last.msgId)
            n++
        }
        if (settings.requests) {
            for (g in groups.list().filter { it.role == Groups.OWNER }) {
                for (m in groups.members(g.slotId).filter { it.state == Groups.REQUESTED }) {
                    val key = "req:${g.slotId}:${m.memberId}"
                    if (settings.lastNotified(key) != null) continue
                    val name = contacts.get(m.memberId)?.let { it.petname ?: it.nickname } ?: m.memberId.take(16)
                    show(key, REQUESTS, g.name, listOf(name + tr(" 申请在这里发帖", " asks to post here")), 1, open = "group:${g.slotId}", manage = true)
                    settings.setLastNotified(key, m.at.toString())
                    n++
                }
            }
        }
        return n
    }

    /** Takes down the notification of [key] (the conversation was opened). */
    fun cancel(key: String) = manager.cancel(key.hashCode())

    private fun show(key: String, channel: String, title: String, lines: List<String>, count: Int, open: String = key, manage: Boolean = false) {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN)
            .putExtra(EXTRA_TALK, open)
            .putExtra(EXTRA_MANAGE, manage)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(context, key.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val summary = if (count == 1) tr("1 条新消息", "1 new message") else tr("$count 条新消息", "$count new messages")
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(title)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setNumber(count)
            .setCategory(if (channel == DIRECT) NotificationCompat.CATEGORY_MESSAGE else NotificationCompat.CATEGORY_SOCIAL)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            // On the lock screen: who, never what.
            .setPublicVersion(
                NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_launcher)
                    .setContentTitle(title).setContentText(summary).build(),
            )
        if (settings.hideText) {
            builder.setContentText(summary)
        } else {
            builder.setContentText(lines.last())
            if (lines.size > 1) {
                val style = NotificationCompat.InboxStyle().setSummaryText(summary)
                lines.forEach { style.addLine(it) }
                builder.setStyle(style)
            } else {
                builder.setStyle(NotificationCompat.BigTextStyle().bigText(lines.last()))
            }
        }
        manager.notify(key.hashCode(), builder.build())
    }

    private fun channels() {
        if (manager.getNotificationChannel(DIRECT) != null) return
        manager.createNotificationChannel(NotificationChannel(DIRECT, tr("私聊", "Direct chats"), NotificationManager.IMPORTANCE_HIGH))
        manager.createNotificationChannel(NotificationChannel(GROUPS, tr("群组", "Groups"), NotificationManager.IMPORTANCE_DEFAULT))
        manager.createNotificationChannel(NotificationChannel(REQUESTS, tr("加入申请", "Join requests"), NotificationManager.IMPORTANCE_DEFAULT))
    }

    companion object {
        const val DIRECT = "talk_direct"
        const val GROUPS = "talk_groups"
        const val REQUESTS = "talk_requests"
        const val ACTION_OPEN = "com.wing.mobileagent.OPEN_TALK"
        const val EXTRA_TALK = "talk"
        const val EXTRA_MANAGE = "manage"
    }
}
