package io.github.secnewt.messages.sms

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * Which chats count as empty. Android leaves a one-person chat behind each time a group
 * picture message moves to its group, and those must stay out of People; but no chat with
 * a message in it, even one still waiting to download, may ever be hidden.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MessageStoreEmptyChatsTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun emptyById() = MessageStore(app).chats().associate { it.threadId to it.empty }

    @Test
    fun `only chats with no text and no picture message are empty`() {
        Robolectric.setupContentProvider(Threads::class.java, "mms-sms")
        Robolectric.setupContentProvider(Texts::class.java, "sms")
        Robolectric.setupContentProvider(Pictures::class.java, "mms")
        assertEquals(
            mapOf(
                1L to false, // a text
                2L to false, // a picture message still waiting to download
                3L to true, // nothing: the leftover from a group picture message
                4L to true, // only a delivery report, which isn't a message
                5L to true, // only a draft Android kept, which the chat doesn't show
            ),
            emptyById(),
        )
    }

    @Test
    fun `if Android won't say which chats have messages, none is taken for empty`() {
        Robolectric.setupContentProvider(Threads::class.java, "mms-sms")
        // No "sms" or "mms" store answers.
        assertEquals((1L..5L).associateWith { false }, emptyById())
    }

    @Test
    fun `if Android fails while saying which chats have messages, the list still loads with none taken for empty`() {
        Robolectric.setupContentProvider(Threads::class.java, "mms-sms")
        Robolectric.setupContentProvider(Broken::class.java, "sms")
        Robolectric.setupContentProvider(Pictures::class.java, "mms")
        assertEquals((1L..5L).associateWith { false }, emptyById())
    }

    /** Five one-person chats, with made-up numbers. */
    class Threads : Fake() {
        override fun rows(uri: Uri, projection: Array<String>?, selection: String?): Cursor = when (uri.lastPathSegment) {
            "canonical-addresses" -> MatrixCursor(arrayOf("_id", "address")).apply {
                (1L..5L).forEach { addRow(arrayOf<Any>(it, "21455501${it}0")) }
            }
            "conversations" -> MatrixCursor(arrayOf("_id", "date", "recipient_ids", "snippet")).apply {
                (1L..5L).forEach { addRow(arrayOf<Any>(it, 1_700_000_000_000L - it, "$it", "Hello")) }
            }
            else -> MatrixCursor(projection ?: arrayOf("_id"))
        }
    }

    /** A text in chat 1 and a draft (type 3) in chat 5. */
    class Texts : Fake() {
        override fun rows(uri: Uri, projection: Array<String>?, selection: String?): Cursor =
            MatrixCursor(projection ?: arrayOf("_id")).apply {
                if (projection?.toList() != listOf("thread_id")) return@apply
                listOf(1L to 1, 5L to 3).forEach { (thread, type) ->
                    if (selection == null || selection != "type != $type") addRow(arrayOf<Any>(thread))
                }
            }
    }

    /** A message store that fails when asked. */
    class Broken : Fake() {
        override fun rows(uri: Uri, projection: Array<String>?, selection: String?): Cursor =
            if (projection?.toList() == listOf("thread_id")) throw IllegalStateException("store went away") else MatrixCursor(projection ?: arrayOf("_id"))
    }

    /** A waiting picture message (type 130) in chat 2 and a delivery report (134) in chat 4. */
    class Pictures : Fake() {
        override fun rows(uri: Uri, projection: Array<String>?, selection: String?): Cursor =
            MatrixCursor(projection ?: arrayOf("_id")).apply {
                if (projection?.toList() != listOf("thread_id")) return@apply
                listOf(2L to 130, 4L to 134).forEach { (thread, type) ->
                    if (selection == null || "$type" in selection.substringAfter("IN (").substringBefore(")")) addRow(arrayOf<Any>(thread))
                }
            }
    }

    abstract class Fake : ContentProvider() {
        abstract fun rows(uri: Uri, projection: Array<String>?, selection: String?): Cursor
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?) =
            rows(uri, projection, selection)
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
    }
}
