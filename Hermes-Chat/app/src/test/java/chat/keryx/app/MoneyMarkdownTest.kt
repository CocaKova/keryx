package chat.keryx.app

import chat.keryx.app.presentation.ui.components.MarkdownCache
import chat.keryx.core.protocol.MathUnicode
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.MarkdownParser
import org.junit.Assert.assertEquals
import org.junit.Test

/** Two bold prices on one line are two bold prices, not one long bold formula. */
class MoneyMarkdownTest {
    private val line = "**\$100/hr** now (changed 10-23); before that it was **\$75/hr**."

    private fun bold(text: String, parser: MarkdownParser): List<String> {
        val out = mutableListOf<String>()
        fun walk(n: ASTNode) {
            if (n.type == MarkdownElementTypes.STRONG) out += n.getTextInNode(text).toString() else n.children.forEach(::walk)
        }
        walk(parser.buildMarkdownTreeFromString(text))
        return out
    }

    @Test fun `two bold prices stay two`() {
        val body = MathUnicode.render(line)
        assertEquals(line, body)
        assertEquals(listOf("**\$100/hr**", "**\$75/hr**"), bold(body, MarkdownCache.parser))
    }

    /** If this fails the library changed its own rule, and ChatFlavour may no longer be needed. */
    @Test fun `the stock flavour is what got it wrong`() {
        assertEquals(1, bold(line, MarkdownParser(GFMFlavourDescriptor())).size)
    }

    @Test fun `the rest of github markdown is untouched`() {
        val text = "~~old~~ **new** `\$x\$` [a](https://b.example)\n\n| a | b |\n|---|---|\n| \$1 | \$2 |"
        val types = mutableSetOf<Any>()
        fun walk(n: ASTNode) { types += n.type; n.children.forEach(::walk) }
        walk(MarkdownCache.parser.buildMarkdownTreeFromString(text))
        for (t in listOf(GFMElementTypes.STRIKETHROUGH, MarkdownElementTypes.STRONG, MarkdownElementTypes.CODE_SPAN,
            MarkdownElementTypes.INLINE_LINK, GFMElementTypes.TABLE)) assert(t in types) { "$t missing" }
    }
}
