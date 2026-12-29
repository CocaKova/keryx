package chat.keryx.app

import chat.keryx.app.texts.TextChoices
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Texts (3.2): who a send's `to` may mean, and which chat a one-tap Send goes to. A group whose
 * title only contains the name must never take the default from the person the name found.
 * Synthetic names only.
 */
class TextChoicesTest {
    private val titles = listOf("Sam's birthday crew", "Sam", "Book club")

    private fun groups(to: String, personMatched: Boolean) =
        TextChoices.groups(to, titles, personMatched) { it }

    @Test
    fun `a matched person keeps only the group with exactly that title`() {
        assertEquals(listOf("Sam"), groups("sam", personMatched = true))
        assertEquals(emptyList<String>(), groups("Book", personMatched = true))
    }

    @Test
    fun `with no person a containing title is offered, exact titles first`() {
        assertEquals(listOf("Sam", "Sam's birthday crew"), groups(" Sam ", personMatched = false))
        assertEquals(listOf("Book club"), groups("book", personMatched = false))
        assertEquals(emptyList<String>(), groups("  ", personMatched = false))
    }

    @Test
    fun `a matched person is the default, groups only follow`() {
        val ordered = TextChoices.ordered(listOf("group:Sam"), listOf("person:Sam", "sms:Sam"), personMatched = true)
        assertEquals("person:Sam", ordered.first())
        assertEquals(listOf("person:Sam", "sms:Sam", "group:Sam"), ordered)
    }

    @Test
    fun `with no person a group may lead`() {
        val ordered = TextChoices.ordered(listOf("group:Book club"), emptyList(), personMatched = false)
        assertEquals(listOf("group:Book club"), ordered)
    }
}
