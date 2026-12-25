package io.github.secnewt.messages.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import io.github.secnewt.messages.MainActivity
import io.github.secnewt.messages.R
import io.github.secnewt.messages.chats.Codes
import io.github.secnewt.messages.chats.Message
import io.github.secnewt.messages.chats.Person
import io.github.secnewt.messages.reactions.ParsedReaction
import io.github.secnewt.messages.settings.ReactionNotify
import io.github.secnewt.messages.settings.SettingsStore
import io.github.secnewt.messages.settings.Speaker
import io.github.secnewt.messages.settings.Speaking
import io.github.secnewt.messages.sms.MessageStore
import androidx.core.app.Person as NotificationPerson

/**
 * The app's notifications. One per chat, listing its unread texts, with Reply, Mark read and
 * (for a sign-in code) Copy. Reactions get their own quiet one, never a text-style one.
 */
class Notifier(private val context: Context) {

    private val manager = NotificationManagerCompat.from(context)
    private val settings = SettingsStore(context)

    init {
        val system = context.getSystemService(NotificationManager::class.java)
        system.createNotificationChannel(
            NotificationChannel(CHANNEL_MESSAGES, "Messages", NotificationManager.IMPORTANCE_HIGH),
        )
        system.createNotificationChannel(
            NotificationChannel(CHANNEL_REACTIONS, "Reactions", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Someone reacted to a message. Quiet by default."
            },
        )
    }

    private fun allowed() =
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /**
     * Shows (or clears) a chat's notification from its unread texts. [announce] when a new
     * message just arrived, to say who it's from (if that's turned on).
     */
    fun update(threadId: Long, announce: Boolean = false) {
        if (!allowed()) return
        val store = MessageStore(context)
        val unread = store.unreadTexts(threadId)
        if (settings.muted(threadId)) {
            manager.cancel(threadId.toInt())
            return
        }
        if (unread.isEmpty()) {
            manager.cancel(threadId.toInt())
            return
        }
        val chat = store.chats().firstOrNull { it.threadId == threadId }
        val people = chat?.people ?: store.people(threadId)
        val me = NotificationPerson.Builder().setName("You").build()
        val style = NotificationCompat.MessagingStyle(me)
        if (people.size > 1) style.setGroupConversation(true).setConversationTitle(chat?.title ?: people.joinToString(", ") { it.shownName })
        // Each sender once (their photo is read once), however many messages they sent.
        val senders = mutableMapOf<String, NotificationPerson>()
        unread.forEach { message ->
            val from = message.from?.let { p -> senders.getOrPut(p.address) { Conversations.notificationPerson(context, p) } }
            // A picture shows in the notification itself. Android shows a picture *instead of* its
            // line's words, so the words get a line of their own first.
            val picture = message.images.firstOrNull()?.let { NotifyPictures.share(context, it) }
            if (message.body.isNotBlank() || picture == null) {
                style.addMessage(message.body.ifBlank { io.github.secnewt.messages.chats.Previews.of(message) }, message.timeMillis, from)
            }
            if (picture != null) {
                style.addMessage(
                    NotificationCompat.MessagingStyle.Message("📷 Picture", message.timeMillis, from).setData("image/jpeg", picture),
                )
            }
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(open(threadId))
            .setAutoCancel(true)
            .addAction(markRead(threadId))
        // A conversation: its own place in the shade, and it can be a priority or have its own sound.
        chat?.let { Conversations.publish(context, it) }?.let { id ->
            builder.setShortcutId(id).setLocusId(androidx.core.content.LocusIdCompat(id))
        }
        lockScreen(
            builder,
            CHANNEL_MESSAGES,
            chat?.title ?: people.joinToString(", ") { it.shownName },
            if (unread.size == 1) "New message" else "${unread.size} new messages",
        )
        // Replying works for groups too: the reply goes to everyone, as a group message.
        if (people.isNotEmpty()) builder.addAction(reply(threadId))
        Codes.find(unread.last().body)?.let { builder.addAction(copy(it)) }
        post(threadId.toInt(), builder.build())
        if (announce) {
            val last = unread.last()
            last.from?.let { from ->
                val group = if (people.size > 1) store.chats().firstOrNull { it.threadId == threadId }?.name ?: "a group" else null
                // While locked, say no more than the lock screen shows: who, or nothing at all.
                val locked = context.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true
                val lock = settings.settings().lockScreen
                val readIt = settings.settings().readMessage && !(locked && lock != io.github.secnewt.messages.settings.LockScreen.SHOW)
                val body = if (readIt) last.body.ifBlank { if (last.images.isNotEmpty()) "a picture" else "" } else null
                if (!(locked && lock == io.github.secnewt.messages.settings.LockScreen.HIDE_ALL)) {
                    Speaker.announce(context, Speaking.text(from.name, from.address, group, body))
                }
            }
        }
    }

    /** "Vera ❤️ your message “Let's do lunch…”", quietly. */
    fun reaction(threadId: Long, from: Person, reaction: ParsedReaction, target: Message?) {
        if (!allowed() || reaction.removed || settings.muted(threadId)) return
        val how = settings.settings().reactions
        if (how == ReactionNotify.OFF) return
        val quote = (target?.body ?: reaction.quoted.removeSurrounding("\"")).let { if (it.length > 60) it.take(57) + "…" else it }
        val what = if (reaction.picture) "picture" else "message"
        val whose = if (target == null || target.mine) "your $what" else "${target.from?.shownName}'s $what"
        val text = if (reaction.picture) "${from.shownName} ${reaction.emoji} $whose" else "${from.shownName} ${reaction.emoji} $whose “$quote”"
        val channel = if (how == ReactionNotify.LIKE_A_TEXT) CHANNEL_MESSAGES else CHANNEL_REACTIONS
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("${from.shownName} reacted ${reaction.emoji}")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open(threadId))
            .setAutoCancel(true)
            .setSilent(how != ReactionNotify.LIKE_A_TEXT)
            .let { lockScreen(it, channel, from.shownName, "New reaction") }
            .build()
        post(REACTION_ID_OFFSET + threadId.toInt(), notification)
    }

    /**
     * What shows while the phone is locked (Settings): everything (as far as Android's own lock
     * screen setting allows), who it's from with [hidden] in place of the words, or nothing.
     */
    private fun lockScreen(builder: NotificationCompat.Builder, channel: String, who: String, hidden: String): NotificationCompat.Builder =
        when (settings.settings().lockScreen) {
            io.github.secnewt.messages.settings.LockScreen.SHOW -> builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            io.github.secnewt.messages.settings.LockScreen.HIDE_WORDS -> builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(
                NotificationCompat.Builder(context, channel)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(who)
                    .setContentText(hidden)
                    .build(),
            )
            io.github.secnewt.messages.settings.LockScreen.HIDE_ALL -> builder.setVisibility(NotificationCompat.VISIBILITY_SECRET)
        }

    /** A picture message couldn't download; the chat has a Download button to try again. */
    fun mmsFailed(threadId: Long) {
        val text = "A picture or group message couldn't download. Open the chat and tap Download to try again."
        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("A message couldn't download")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open(threadId))
            .setAutoCancel(true)
            .build()
        post(MMS_ID + threadId.toInt(), notification)
    }

    /** A reply from the notification couldn't be sent; say so, so it isn't thought gone. */
    fun replyFailed(threadId: Long, why: String) {
        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Your reply wasn't sent")
            .setContentText(why)
            .setStyle(NotificationCompat.BigTextStyle().bigText(why))
            .setContentIntent(open(threadId))
            .setAutoCancel(true)
            .build()
        post(threadId.toInt(), notification)
    }

    fun cancel(threadId: Long) = manager.cancel(threadId.toInt())

    private fun post(id: Int, notification: android.app.Notification) {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        try {
            manager.notify(id, notification)
        } catch (e: SecurityException) {
            // Notifications were turned off between the check and now.
        }
    }

    private fun open(threadId: Long): PendingIntent = PendingIntent.getActivity(
        context,
        threadId.toInt(),
        Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_THREAD, threadId).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun markRead(threadId: Long) = NotificationCompat.Action.Builder(
        0,
        "Mark read",
        PendingIntent.getBroadcast(
            context,
            threadId.toInt(),
            Intent(context, ActionReceiver::class.java).setAction(ActionReceiver.MARK_READ).putExtra(ActionReceiver.EXTRA_THREAD, threadId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ),
    ).setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ).build()

    private fun reply(threadId: Long): NotificationCompat.Action {
        val input = RemoteInput.Builder(ActionReceiver.EXTRA_REPLY).setLabel("Reply").build()
        // Mutable: Android puts the typed reply into it.
        val intent = PendingIntent.getBroadcast(
            context,
            threadId.toInt(),
            Intent(context, ActionReceiver::class.java).setAction(ActionReceiver.REPLY)
                .putExtra(ActionReceiver.EXTRA_THREAD, threadId),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Action.Builder(0, "Reply", intent)
            .addRemoteInput(input)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setAllowGeneratedReplies(false)
            .build()
    }

    private fun copy(code: String) = NotificationCompat.Action.Builder(
        0,
        "Copy $code",
        PendingIntent.getBroadcast(
            context,
            code.hashCode(),
            Intent(context, ActionReceiver::class.java).setAction(ActionReceiver.COPY_CODE).putExtra(ActionReceiver.EXTRA_CODE, code),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ),
    ).build()

    companion object {
        const val CHANNEL_MESSAGES = "messages"
        const val CHANNEL_REACTIONS = "reactions"
        private const val REACTION_ID_OFFSET = 1_000_000
        private const val MMS_ID = 2_000_000
    }
}
