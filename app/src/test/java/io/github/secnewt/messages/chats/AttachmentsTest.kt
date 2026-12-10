package io.github.secnewt.messages.chats

import org.junit.Assert.assertEquals
import org.junit.Test

class AttachmentsTest {

    private val photo = Attachment("content://media/1", "beach.jpg", "image/jpeg")
    private val card = Attachment("content://contacts/2", "Vera.vcf", "text/x-vcard")

    @Test
    fun whatIsPackedComesBackTheSame() {
        assertEquals(listOf(photo, card), Attachments.unpack(Attachments.pack(listOf(photo, card))))
        assertEquals(emptyList<Attachment>(), Attachments.unpack(Attachments.pack(emptyList())))
    }

    @Test
    fun aCutOffAttachmentIsDroppedNotGuessedAt() {
        assertEquals(listOf(photo), Attachments.unpack(Attachments.pack(listOf(photo)) + listOf("content://media/9", "half")))
    }
}
