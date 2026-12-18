package io.github.secnewt.messages.chats

import org.junit.Assert.assertEquals
import org.junit.Test

class ShortTitleTest {

    private fun chat(vararg people: Person, name: String? = null) = Chat(1, people.toList(), "hi", 1, name = name)
    private val vera = Person("+19725550111", "Vera")
    private val sam = Person("+12145550122", "Sam")
    private val ana = Person("+14695550133", "Ana")
    private val bare1 = Person("+19035550144")
    private val bare2 = Person("+12145550155")

    @Test fun smallGroupShowsEveryone() =
        assertEquals(chat(vera, sam, ana).title, chat(vera, sam, ana).shortTitle)

    @Test fun bigGroupShowsTwoAndACount() =
        assertEquals("Vera, Sam + 3 more", chat(vera, sam, ana, bare1, bare2).shortTitle)

    @Test fun savedContactsComeBeforeBareNumbers() =
        assertEquals("Vera, Ana + 2 more", chat(bare1, vera, bare2, ana).shortTitle)

    @Test fun namedGroupKeepsItsName() =
        assertEquals("Book club", chat(vera, sam, ana, bare1, name = "Book club").shortTitle)
}
