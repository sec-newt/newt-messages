package io.github.secnewt.messages.chats

import androidx.compose.runtime.saveable.Saver

/** Attachments written as plain words and back, so they can be kept when Android rebuilds the screen. */
object Attachments {

    /** Each attachment as three entries in a row: where it is, its name, its type. */
    fun pack(attachments: List<Attachment>): List<String> = attachments.flatMap { listOf(it.uri, it.name, it.type) }

    /** The other way. Anything left over that isn't a whole attachment is dropped. */
    fun unpack(packed: List<String>): List<Attachment> =
        packed.chunked(3).filter { it.size == 3 }.map { (uri, name, type) -> Attachment(uri, name, type) }

    val saver: Saver<List<Attachment>, Any> = Saver(save = { ArrayList(pack(it)) }, restore = { saved ->
        @Suppress("UNCHECKED_CAST")
        unpack(saved as List<String>)
    })
}
