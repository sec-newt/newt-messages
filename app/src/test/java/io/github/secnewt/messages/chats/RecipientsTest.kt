package io.github.secnewt.messages.chats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecipientsTest {

    private val people = listOf(
        ContactNumber("Vera Holt", "+19725550111", "Mobile"),
        ContactNumber("Pastor Dave", "+14695550133"),
        ContactNumber("Bob", "+12145550122"),
        ContactNumber("Beverly Stone", "+18175550144"),
    )

    @Test
    fun `names match by word start, best first`() {
        assertEquals(listOf("Vera Holt", "Beverly Stone"), Recipients.search(people, "ver").map { it.name })
        assertEquals(listOf("Vera Holt"), Recipients.search(people, "hol").map { it.name })
        assertEquals(listOf("Pastor Dave"), Recipients.search(people, "dave").map { it.name })
    }

    @Test
    fun `numbers match by digits`() {
        assertEquals(listOf("Bob"), Recipients.search(people, "214-555").map { it.name })
        assertEquals(emptyList<String>(), Recipients.search(people, "55").map { it.name })
    }

    @Test
    fun `empty search lists everyone A to Z`() {
        assertEquals(listOf("Beverly Stone", "Bob", "Pastor Dave", "Vera Holt"), Recipients.search(people, "").map { it.name })
    }

    @Test
    fun `typed numbers`() {
        assertEquals("(972) 555-0111", Recipients.typedNumber(" (972) 555-0111 "))
        assertEquals("262966", Recipients.typedNumber("262966"))
        assertNull(Recipients.typedNumber("vera"))
        assertNull(Recipients.typedNumber("12"))
    }
}
