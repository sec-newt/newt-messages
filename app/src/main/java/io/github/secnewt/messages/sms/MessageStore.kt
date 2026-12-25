package io.github.secnewt.messages.sms

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import io.github.secnewt.messages.chats.Addressee
import io.github.secnewt.messages.chats.Attachment
import io.github.secnewt.messages.chats.Chat
import io.github.secnewt.messages.chats.GroupNames
import io.github.secnewt.messages.chats.Message
import io.github.secnewt.messages.chats.MessageDetails
import io.github.secnewt.messages.chats.Person
import io.github.secnewt.messages.chats.Previews
import io.github.secnewt.messages.chats.SendStatus
import io.github.secnewt.messages.reactions.Folding
import io.github.secnewt.messages.reactions.Reactions

/**
 * Reads and writes Android's shared message store (the same one every messaging app uses, so
 * switching apps loses nothing). Only the default messaging app may write to it. Texts (SMS)
 * and picture or group messages (MMS) are read together; MMS messages get negative ids here so
 * the two never collide.
 */
class MessageStore(private val context: Context) {

    private val resolver get() = context.contentResolver

    // Shared by the screens' background loads, so these caches must be safe across threads.
    private val known = java.util.concurrent.ConcurrentHashMap<String, Person>()
    private val groupNames = GroupNames(context)
    private val drafts = io.github.secnewt.messages.chats.Drafts(context)
    private val chatSettings = io.github.secnewt.messages.settings.SettingsStore(context)
    private val personColors = io.github.secnewt.messages.chats.PersonColorStore(context)

    /** Every chat, newest first. */
    fun chats(): List<Chat> {
        val threads = Telephony.Threads.CONTENT_URI.buildUpon().appendQueryParameter("simple", "true").build()
        val columns = arrayOf(Telephony.Threads._ID, Telephony.Threads.DATE, Telephony.Threads.RECIPIENT_IDS, Telephony.Threads.SNIPPET)
        val unread = unreadByThread()
        val addresses = canonicalAddresses()
        val failed = failedByThread()
        return resolver.query(threads, columns, null, null, "${Telephony.Threads.DATE} DESC")?.use { c ->
            // Asked after the chats, so a chat whose first message just came in isn't taken for empty.
            val withMessages = threadsWithMessages()
            buildList {
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val people = c.getString(2).orEmpty().split(' ').mapNotNull { it.toLongOrNull()?.let(addresses::get) }.map(::person)
                    if (people.isEmpty()) continue
                    val shown = Previews.fromSummary(c.getString(3).orEmpty()) ?: Previews.of(raw(id, limit = 1).lastOrNull())
                    add(Chat(id, people, shown, c.getLong(1), unread = unread[id] ?: 0, name = groupNames.name(id), pinned = chatSettings.pinned(id), muted = chatSettings.muted(id), colors = personColors.colors(id, people), draft = drafts.draft(id), failed = (failed[id] ?: 0L) >= c.getLong(1) - 1000, archived = chatSettings.archived(id, c.getLong(1)), empty = withMessages != null && id !in withMessages))
                }
            }
        }.orEmpty()
    }

    /** A chat's messages as shown (reactions folded onto their messages), oldest first. */
    fun messages(threadId: Long, limit: Int = PAGE): List<Message> = Folding.fold(raw(threadId, limit))

    /** The newest [limit] stored messages, shown, and whether there are older ones beyond them. */
    data class Page(val messages: List<Message>, val hasOlder: Boolean)

    fun page(threadId: Long, limit: Int = PAGE): Page {
        val sms = rawSms(threadId, limit)
        val mms = rawMms(threadId, limit)
        val all = (sms + mms).sortedBy { it.timeMillis }
        // Either kind filling its limit means there may be more of it.
        val hasOlder = sms.size >= limit || mms.size >= limit || all.size > limit
        return Page(Folding.fold(all.takeLast(limit)), hasOlder)
    }

    /**
     * What a chat shows the moment it opens, while [page] loads the rest: the newest [FIRST]
     * messages. A reaction to a message further back is left out until then, rather than
     * showing on its own line and then jumping onto its message. A chat that fits in [FIRST]
     * is all here, so it shows exactly as [page] will.
     */
    fun opening(threadId: Long): Page {
        val newest = raw(threadId, FIRST)
        return Page(Folding.fold(newest, keepOrphans = newest.size < FIRST), hasOlder = false)
    }

    /** Every stored message (SMS and MMS), reactions included, oldest first. */
    fun raw(threadId: Long, limit: Int = 600): List<Message> =
        (rawSms(threadId, limit) + rawMms(threadId, limit)).sortedBy { it.timeMillis }.takeLast(limit)

    private fun rawSms(threadId: Long, limit: Int): List<Message> {
        val columns = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE,
            Telephony.Sms.STATUS,
        )
        val now = System.currentTimeMillis()
        // Not drafts: another app's unsent draft isn't a message anyone sent.
        return resolver.query(
            Telephony.Sms.CONTENT_URI,
            columns,
            "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.TYPE} != ${Telephony.Sms.MESSAGE_TYPE_DRAFT}",
            arrayOf(threadId.toString()),
            "${Telephony.Sms.DATE} DESC LIMIT $limit",
        )?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val type = c.getInt(4)
                    val incoming = type == Telephony.Sms.MESSAGE_TYPE_INBOX
                    val date = c.getLong(3)
                    add(
                        Message(
                            c.getLong(0),
                            c.getString(2).orEmpty(),
                            date,
                            if (incoming) person(c.getString(1).orEmpty()) else null,
                            status = SendStatus.ofSms(type, if (c.isNull(5)) -1 else c.getInt(5), date, now),
                        ),
                    )
                }
            }.asReversed()
        }.orEmpty()
    }

    /** Picture and group messages in a chat, oldest first. */
    private fun rawMms(threadId: Long, limit: Int, unreadOnly: Boolean = false): List<Message> {
        val columns = arrayOf(Telephony.Mms._ID, Telephony.Mms.DATE, Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_TYPE)
        var where = "${Telephony.Mms.THREAD_ID} = ? AND $REAL_MMS AND ${Telephony.Mms.MESSAGE_BOX} != ${Telephony.Mms.MESSAGE_BOX_DRAFTS}"
        if (unreadOnly) where += " AND ${Telephony.Mms.READ} = 0 AND ${Telephony.Mms.MESSAGE_BOX} = ${Telephony.Mms.MESSAGE_BOX_INBOX}"
        data class Row(val id: Long, val date: Long, val box: Int, val waiting: Boolean) {
            val incoming get() = box == Telephony.Mms.MESSAGE_BOX_INBOX
        }
        val rows = resolver.query(Telephony.Mms.CONTENT_URI, columns, where, arrayOf(threadId.toString()), "${Telephony.Mms.DATE} DESC LIMIT $limit")?.use { c ->
            buildList { while (c.moveToNext()) add(Row(c.getLong(0), c.getLong(1), c.getInt(2), c.getInt(3) == PDU_HEADERS_NOTIFICATION)) }
        }.orEmpty()
        val now = System.currentTimeMillis()
        // Every message's words and files in one query, instead of one per message.
        val allParts = parts(rows.filterNot { it.waiting }.map { it.id })
        return rows.map { row ->
            val id = row.id
            val waiting = row.waiting
            val found = allParts[id] ?: Parts()
            val from = if (row.incoming) person(mmsSender(id).orEmpty()) else null
            Message(
                -id,
                if (waiting) "Picture or group message, not downloaded yet" else found.text,
                row.date * 1000,
                from,
                images = found.images,
                files = found.files,
                waiting = waiting,
                status = SendStatus.ofMms(row.box, row.date * 1000, now),
            )
        }.asReversed()
    }

    private data class Parts(val text: String = "", val images: List<String> = emptyList(), val files: List<Attachment> = emptyList())

    /** Messages' words, pictures and other files, for many messages in one query. */
    private fun parts(mmsIds: List<Long>): Map<Long, Parts> {
        if (mmsIds.isEmpty()) return emptyMap()
        val text = mutableMapOf<Long, StringBuilder>()
        val images = mutableMapOf<Long, MutableList<String>>()
        val files = mutableMapOf<Long, MutableList<Attachment>>()
        // In chunks, so the query never gets too long for SQLite.
        mmsIds.chunked(400).forEach { chunk ->
            resolver.query(
                Uri.parse("content://mms/part"),
                arrayOf(
                    Telephony.Mms.Part.MSG_ID,
                    Telephony.Mms.Part._ID,
                    Telephony.Mms.Part.CONTENT_TYPE,
                    Telephony.Mms.Part.TEXT,
                    Telephony.Mms.Part.FILENAME,
                    Telephony.Mms.Part.NAME,
                    Telephony.Mms.Part.CONTENT_LOCATION,
                ),
                "${Telephony.Mms.Part.MSG_ID} IN (${chunk.joinToString(",")})",
                null,
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val mid = c.getLong(0)
                    val type = c.getString(2).orEmpty().lowercase()
                    val uri = "content://mms/part/${c.getLong(1)}"
                    when {
                        type == "text/plain" -> c.getString(3)?.let { words ->
                            val b = text.getOrPut(mid) { StringBuilder() }
                            if (b.isNotEmpty()) b.append('\n')
                            b.append(words)
                        }
                        // The layout file that says where things go on screen; nothing to show.
                        type == "application/smil" -> Unit
                        type.startsWith("image/") -> images.getOrPut(mid) { mutableListOf() } += uri
                        else -> {
                            val name = listOf(c.getString(4), c.getString(5), c.getString(6)).firstOrNull { !it.isNullOrBlank() } ?: "attachment"
                            files.getOrPut(mid) { mutableListOf() } += Attachment(uri, name, type)
                        }
                    }
                }
            }
        }
        return mmsIds.associateWith { Parts(text[it]?.toString().orEmpty(), images[it].orEmpty(), files[it].orEmpty()) }
    }

    /** Who sent an incoming MMS (address type 137 is "from"). */
    private val senders = java.util.concurrent.ConcurrentHashMap<Long, String>()

    private fun mmsSender(mmsId: Long): String? = senders[mmsId] ?: run {
        resolver.query(
            Uri.parse("content://mms/$mmsId/addr"),
            arrayOf(Telephony.Mms.Addr.ADDRESS),
            "${Telephony.Mms.Addr.TYPE} = 137",
            null,
            null,
        )?.use { if (it.moveToFirst()) it.getString(0) else null }?.also { senders[mmsId] = it }
    }

    /**
     * Who a message was really from and to, and when, as stored with it (for Details). Null
     * if it's gone. Picture and group messages keep their full To and Cc lists.
     */
    fun details(message: Message): MessageDetails? {
        val mine = io.github.secnewt.messages.mms.OwnNumbers.of(context)
        val same = { a: String, b: String -> android.telephony.PhoneNumberUtils.compare(a, b) }
        if (message.id < 0) {
            val id = -message.id
            val times = resolver.query(
                Uri.withAppendedPath(Telephony.Mms.CONTENT_URI, id.toString()),
                arrayOf(Telephony.Mms.DATE, Telephony.Mms.DATE_SENT),
                null,
                null,
                null,
            )?.use { if (it.moveToFirst()) it.getLong(0) to it.getLong(1) else null } ?: return null
            val rows = resolver.query(
                Uri.parse("content://mms/$id/addr"),
                arrayOf(Telephony.Mms.Addr.ADDRESS, Telephony.Mms.Addr.TYPE),
                null,
                null,
                null,
            )?.use { c -> buildList { while (c.moveToNext()) add(c.getString(0).orEmpty() to c.getInt(1)) } }.orEmpty()
            val (from, to, cc) = MessageDetails.sort(rows, mine, same, ::person)
            return MessageDetails(
                picture = true,
                from = from,
                to = to,
                cc = cc,
                sentMillis = times.second.takeIf { it > 0 }?.times(1000),
                receivedMillis = times.first * 1000,
            )
        }
        return resolver.query(
            Uri.withAppendedPath(Telephony.Sms.CONTENT_URI, message.id.toString()),
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.TYPE, Telephony.Sms.DATE, Telephony.Sms.DATE_SENT),
            null,
            null,
            null,
        )?.use { c ->
            if (!c.moveToFirst()) return@use null
            val them = Addressee(person(c.getString(0).orEmpty()), me = false)
            val me = Addressee(Person(mine.firstOrNull().orEmpty()), me = true)
            val incoming = c.getInt(1) == Telephony.Sms.MESSAGE_TYPE_INBOX
            MessageDetails(
                picture = false,
                from = if (incoming) them else me,
                to = listOf(if (incoming) me else them),
                sentMillis = c.getLong(3).takeIf { incoming && it > 0 },
                receivedMillis = c.getLong(2),
            )
        }
    }

    /** A not-yet-downloaded message: its notice, where it waits at the carrier, and the SIM it came in on. */
    data class Waiting(val notice: Uri, val location: String, val subscription: Int)

    /** Where a not-yet-downloaded message waits at the carrier, for Retry. */
    fun waitingNotice(messageId: Long): Waiting? {
        val uri = Uri.withAppendedPath(Telephony.Mms.CONTENT_URI, (-messageId).toString())
        return resolver.query(uri, arrayOf(Telephony.Mms.CONTENT_LOCATION, Telephony.Mms.SUBSCRIPTION_ID), null, null, null)?.use {
            if (!it.moveToFirst()) return@use null
            val location = it.getString(0) ?: return@use null
            Waiting(uri, location, if (it.isNull(1)) -1 else it.getInt(1))
        }
    }

    /** Unread messages in a chat that aren't reactions, oldest first, for its notification. */
    fun unreadTexts(threadId: Long): List<Message> = (unreadSms(threadId) + rawMms(threadId, 50, unreadOnly = true))
        .filter { Reactions.parse(it.body) == null }.sortedBy { it.timeMillis }

    private fun unreadSms(threadId: Long): List<Message> {
        val columns = arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE)
        return resolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            columns,
            "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.READ} = 0",
            arrayOf(threadId.toString()),
            "${Telephony.Sms.DATE} ASC",
        )?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val body = c.getString(2).orEmpty()
                    if (Reactions.parse(body) == null) add(Message(c.getLong(0), body, c.getLong(3), person(c.getString(1).orEmpty())))
                }
            }
        }.orEmpty()
    }

    /** Saves a text that just arrived. Returns its chat, or null if the store refused it. */
    fun saveIncoming(address: String, body: String, sentMillis: Long, subscription: Int, read: Boolean = false): Long? {
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, System.currentTimeMillis())
            put(Telephony.Sms.DATE_SENT, sentMillis)
            put(Telephony.Sms.READ, if (read) 1 else 0)
            put(Telephony.Sms.SEEN, if (read) 1 else 0)
            put(Telephony.Sms.SUBSCRIPTION_ID, subscription)
        }
        val uri = resolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values) ?: return null
        return threadOf(uri)
    }

    /** Saves a text I'm sending, as waiting in the outbox. */
    fun saveOutgoing(address: String, body: String): Uri? {
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, System.currentTimeMillis())
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.SEEN, 1)
        }
        return resolver.insert(Telephony.Sms.Outbox.CONTENT_URI, values)
    }

    /**
     * Moves a sent text to Sent, or marks it failed. A long text goes in parts: one failed part
     * fails the whole text, and a later part going through doesn't undo that.
     */
    fun markSent(uri: Uri, ok: Boolean) {
        if (ok) {
            val values = ContentValues().apply { put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT) }
            resolver.update(uri, values, "${Telephony.Sms.TYPE} != ${Telephony.Sms.MESSAGE_TYPE_FAILED}", null)
        } else {
            val values = ContentValues().apply { put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_FAILED) }
            resolver.update(uri, values, null, null)
        }
    }

    /** The carrier's delivery report: [status] as Android stores it (0 delivered, 32 pending, 64+ failed). */
    fun markDelivered(uri: Uri, status: Int) {
        resolver.update(uri, ContentValues().apply { put(Telephony.Sms.STATUS, status) }, null, null)
    }

    /** A failed text, back in the outbox to try again: (address, words), or null if it's gone. */
    fun requeueSms(id: Long): Pair<String, String>? {
        val uri = Uri.withAppendedPath(Telephony.Sms.CONTENT_URI, id.toString())
        val found = resolver.query(uri, arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0).orEmpty() to it.getString(1).orEmpty() else null } ?: return null
        val values = ContentValues().apply {
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_OUTBOX)
            put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_NONE)
            put(Telephony.Sms.DATE, System.currentTimeMillis())
        }
        resolver.update(uri, values, null, null)
        return found
    }

    /** Messages containing [query], newest first: texts, and the words in picture messages. */
    fun search(query: String, limit: Int = 50): List<io.github.secnewt.messages.chats.SearchHit> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        // SQL LIKE with the user's words escaped, so % and _ are just characters.
        val like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        val hits = mutableListOf<io.github.secnewt.messages.chats.SearchHit>()
        resolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms.THREAD_ID, Telephony.Sms.BODY, Telephony.Sms.DATE),
            "${Telephony.Sms.BODY} LIKE ? ESCAPE '\\'",
            arrayOf(like),
            "${Telephony.Sms.DATE} DESC LIMIT $limit",
        )?.use { c ->
            while (c.moveToNext()) {
                val body = c.getString(1).orEmpty()
                if (Reactions.parse(body) == null) hits += io.github.secnewt.messages.chats.SearchHit(c.getLong(0), body, c.getLong(2))
            }
        }
        resolver.query(
            Uri.parse("content://mms/part"),
            arrayOf(Telephony.Mms.Part.MSG_ID, Telephony.Mms.Part.TEXT),
            "${Telephony.Mms.Part.CONTENT_TYPE} = 'text/plain' AND ${Telephony.Mms.Part.TEXT} LIKE ? ESCAPE '\\'",
            arrayOf(like),
            null,
        )?.use { c ->
            while (c.moveToNext()) {
                val body = c.getString(1).orEmpty()
                if (Reactions.parse(body) != null) continue
                resolver.query(
                    Uri.withAppendedPath(Telephony.Mms.CONTENT_URI, c.getLong(0).toString()),
                    arrayOf(Telephony.Mms.THREAD_ID, Telephony.Mms.DATE),
                    null,
                    null,
                    null,
                )?.use { m -> if (m.moveToFirst()) hits += io.github.secnewt.messages.chats.SearchHit(m.getLong(0), body, m.getLong(1) * 1000) }
            }
        }
        return hits.sortedByDescending { it.timeMillis }.take(limit)
    }

    /** Deletes one message (MMS messages have negative ids here). */
    fun deleteMessage(id: Long): Int =
        if (id < 0) {
            resolver.delete(Uri.withAppendedPath(Telephony.Mms.CONTENT_URI, (-id).toString()), null, null)
        } else {
            resolver.delete(Uri.withAppendedPath(Telephony.Sms.CONTENT_URI, id.toString()), null, null)
        }

    /** Deletes a whole chat, texts and picture messages alike. */
    fun deleteChat(threadId: Long): Int =
        resolver.delete(Uri.withAppendedPath(Telephony.Threads.CONTENT_URI, threadId.toString()), null, null)

    fun markRead(threadId: Long) {
        val values = ContentValues().apply {
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.SEEN, 1)
        }
        resolver.update(Telephony.Sms.Inbox.CONTENT_URI, values, "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.READ} = 0", arrayOf(threadId.toString()))
        resolver.update(Telephony.Mms.Inbox.CONTENT_URI, values, "${Telephony.Mms.THREAD_ID} = ? AND ${Telephony.Mms.READ} = 0", arrayOf(threadId.toString()))
    }

    fun threadOf(uri: Uri): Long? =
        resolver.query(uri, arrayOf(Telephony.Sms.THREAD_ID), null, null, null)?.use { if (it.moveToFirst()) it.getLong(0) else null }

    /** The people in a chat. */
    fun people(threadId: Long): List<Person> = chats().firstOrNull { it.threadId == threadId }?.people.orEmpty()

    fun person(address: String): Person = known.getOrPut(address) {
        if (address.isBlank()) return@getOrPut Person(address)
        contacts()[numberKey(address)]?.let { c -> Person(address, c.name, c.photo, c.contact) } ?: Person(address)
    }

    private class Saved(val name: String, val photo: String?, val contact: String?)

    // Every saved number, read once in a single query (not one lookup per chat).
    @Volatile private var savedNumbers: Map<String, Saved>? = null

    private fun contacts(): Map<String, Saved> = savedNumbers ?: try {
        resolver.query(
            android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER,
                android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                android.provider.ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI,
                android.provider.ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                android.provider.ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
            ),
            null,
            null,
            null,
        )?.use { c ->
            buildMap {
                while (c.moveToNext()) {
                    val number = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val contact = android.provider.ContactsContract.Contacts.getLookupUri(c.getLong(3), c.getString(4))?.toString()
                    putIfAbsent(numberKey(number), Saved(name, c.getString(2), contact))
                }
            }
        }.orEmpty()
    } catch (e: SecurityException) {
        // No contacts access: numbers are shown as they are.
        emptyMap()
    }.also { savedNumbers = it }

    /** Contacts may have changed (an edit, a new contact): read them again next time. */
    fun refreshContacts() {
        savedNumbers = null
        known.clear()
    }

    /** One chat's phone numbers, by their ids in the message store, in a single query. */
    private fun canonicalAddresses(): Map<Long, String> =
        resolver.query(Uri.parse("content://mms-sms/canonical-addresses"), null, null, null, null)?.use { c ->
            val id = c.getColumnIndexOrThrow("_id")
            val address = c.getColumnIndexOrThrow("address")
            buildMap { while (c.moveToNext()) c.getString(address)?.let { put(c.getLong(id), it) } }
        }.orEmpty()

    /**
     * When each chat's newest failed message was sent: texts and picture messages marked
     * failed, and ones stuck "sending" (the app was closed mid-send).
     */
    private fun failedByThread(): Map<Long, Long> {
        val newest = mutableMapOf<Long, Long>()
        val stuck = System.currentTimeMillis() - SendStatus.STUCK_AFTER_MILLIS
        resolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms.THREAD_ID, Telephony.Sms.DATE),
            "${Telephony.Sms.TYPE} = ${Telephony.Sms.MESSAGE_TYPE_FAILED} OR (${Telephony.Sms.TYPE} IN " +
                "(${Telephony.Sms.MESSAGE_TYPE_OUTBOX}, ${Telephony.Sms.MESSAGE_TYPE_QUEUED}) AND ${Telephony.Sms.DATE} < $stuck)",
            null,
            null,
        )?.use { c -> while (c.moveToNext()) newest.merge(c.getLong(0), c.getLong(1), ::maxOf) }
        resolver.query(
            Telephony.Mms.CONTENT_URI,
            arrayOf(Telephony.Mms.THREAD_ID, Telephony.Mms.DATE),
            "${Telephony.Mms.MESSAGE_BOX} = ${Telephony.Mms.MESSAGE_BOX_FAILED} OR " +
                "(${Telephony.Mms.MESSAGE_BOX} = ${Telephony.Mms.MESSAGE_BOX_OUTBOX} AND ${Telephony.Mms.DATE} < ${stuck / 1000})",
            null,
            null,
        )?.use { c -> while (c.moveToNext()) newest.merge(c.getLong(0), c.getLong(1) * 1000, ::maxOf) }
        return newest
    }

    /**
     * Chats with at least one text or picture message in them (a waiting one counts; a draft
     * Android kept doesn't, as the chat doesn't show it), or null if Android wouldn't say: then
     * no chat is taken for empty, so none goes missing.
     */
    private fun threadsWithMessages(): Set<Long>? = try {
        val ids = HashSet<Long>()
        resolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms.THREAD_ID),
            "${Telephony.Sms.TYPE} != ${Telephony.Sms.MESSAGE_TYPE_DRAFT}",
            null,
            null,
        )?.use { c -> while (c.moveToNext()) ids += c.getLong(0) } ?: return null
        resolver.query(
            Telephony.Mms.CONTENT_URI,
            arrayOf(Telephony.Mms.THREAD_ID),
            "$REAL_MMS AND ${Telephony.Mms.MESSAGE_BOX} != ${Telephony.Mms.MESSAGE_BOX_DRAFTS}",
            null,
            null,
        )?.use { c -> while (c.moveToNext()) ids += c.getLong(0) } ?: return null
        ids
    } catch (e: RuntimeException) {
        null
    }

    private fun unreadByThread(): Map<Long, Int> {
        val counts = mutableMapOf<Long, Int>()
        resolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms.THREAD_ID, Telephony.Sms.BODY),
            "${Telephony.Sms.READ} = 0",
            null,
            null,
        )?.use { c ->
            while (c.moveToNext()) {
                if (Reactions.parse(c.getString(1).orEmpty()) == null) counts.merge(c.getLong(0), 1, Int::plus)
            }
        }
        resolver.query(Telephony.Mms.Inbox.CONTENT_URI, arrayOf(Telephony.Mms.THREAD_ID), "${Telephony.Mms.READ} = 0 AND $REAL_MMS", null, null)?.use { c ->
            while (c.moveToNext()) counts.merge(c.getLong(0), 1, Int::plus)
        }
        return counts
    }

    /**
     * How many unread messages show in the chat list, all chats together. Newt Home shows the
     * same number, so the two always agree: messages in a chat with no readable number, and
     * delivery or read receipts, aren't counted.
     */
    fun unreadCount(): Int {
        val unread = unreadByThread()
        if (unread.isEmpty()) return 0
        val addresses = canonicalAddresses()
        val threads = Telephony.Threads.CONTENT_URI.buildUpon().appendQueryParameter("simple", "true").build()
        return resolver.query(threads, arrayOf(Telephony.Threads._ID, Telephony.Threads.RECIPIENT_IDS), null, null, null)?.use { c ->
            var total = 0
            while (c.moveToNext()) {
                val shown = c.getString(1).orEmpty().split(' ').any { it.toLongOrNull()?.let(addresses::containsKey) == true }
                if (shown) total += unread[c.getLong(0)] ?: 0
            }
            total
        } ?: 0
    }

    companion object {
        /** How many messages a chat shows at first, and how many more each "Show older messages" adds. */
        const val PAGE = 600

        /** How many messages show first when a chat opens, while the rest of its page loads: more than a screenful. */
        const val FIRST = 50

        /** MMS message type 130: a notice that a message is waiting at the carrier. */
        private const val PDU_HEADERS_NOTIFICATION = 130

        /**
         * Real messages only: sent (128), waiting (130) and downloaded (132). Not delivery
         * reports (134) or read reports (136), which Android also files in the inbox.
         */
        private val REAL_MMS = "${Telephony.Mms.MESSAGE_TYPE} IN (128, 130, 132)"

        /** Numbers compare by their last 10 digits, so "+1 (972) 555-0111" matches "9725550111". */
        private fun numberKey(number: String): String = io.github.secnewt.messages.chats.ChatColors.key(number)
    }
}
