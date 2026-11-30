package io.github.secnewt.messages.reactions

import io.github.secnewt.messages.chats.Message
import io.github.secnewt.messages.chats.Reaction

/**
 * Turns a chat's raw texts into what's shown: reaction texts disappear and become emoji on
 * the message they quote. Removals take an emoji back off. A reaction whose message can't be
 * found (deleted, or too far back) stays as a short line instead of a raw bubble.
 */
object Folding {

    /**
     * [oldestFirst] is every stored text in the chat. Returns the visible ones, oldest first.
     * With [keepOrphans] false, a reaction whose message isn't in [oldestFirst] is left out
     * instead: for a chat's first quick load, where that message is usually just further back
     * and the full load puts the emoji on it.
     */
    fun fold(oldestFirst: List<Message>, keepOrphans: Boolean = true): List<Message> {
        val shown = mutableListOf<Message>()
        for (message in oldestFirst) {
            val reaction = Reactions.parse(message.body)
            if (reaction == null) {
                shown += message
                continue
            }
            val target = Reactions.target(reaction, shown.asReversed())
            if (target == null) {
                if (!reaction.removed && keepOrphans) shown += message.copy(body = orphanText(reaction))
                continue
            }
            val index = shown.indexOf(target)
            val reactions = target.reactions.filterNot { it.emoji == reaction.emoji && it.from == message.from }
            shown[index] = target.copy(
                reactions = if (reaction.removed) reactions else reactions + Reaction(reaction.emoji, message.from),
            )
        }
        return shown
    }

    /** "❤️ to “Let's do lunch”", for a reaction whose message isn't here any more. */
    fun orphanText(reaction: ParsedReaction): String =
        if (reaction.picture) "${reaction.emoji} to a picture" else "${reaction.emoji} to “${reaction.quoted.removeSurrounding("\"")}”"
}
