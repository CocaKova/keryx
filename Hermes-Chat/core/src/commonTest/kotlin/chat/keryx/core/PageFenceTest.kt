package chat.keryx.core

import chat.keryx.core.model.PageFence
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PageFenceTest {
    @Test
    fun theFenceComesFirstAndTheDoctypeStays() {
        val doc = PageFence.fenced("<!-- made by hand -->\n<!DOCTYPE html>\n<html><head><script>theirs()</script></head></html>")
        assertTrue(doc.startsWith("<!-- made by hand -->\n<!DOCTYPE html><meta http-equiv=\"Content-Security-Policy\""))
        assertTrue(doc.indexOf("RTCPeerConnection") in 0 until doc.indexOf("theirs()"))
        assertTrue(PageFence.fenced("<p>no doctype</p>").startsWith("<meta http-equiv"))
    }

    @Test
    fun aDoctypeFurtherDownIsNotTheDocuments() {
        // A script ahead of it would run before the fence.
        assertTrue(PageFence.fenced("<script>theirs()</script><!DOCTYPE html>").startsWith("<meta http-equiv"))
    }

    @Test
    fun aPageThatMayReadDocumentsHasNoOrigin() {
        assertTrue(PageFence.SEALED.startsWith("sandbox allow-scripts"))
        assertFalse("allow-same-origin" in PageFence.SEALED || "allow-popups" in PageFence.SEALED || "allow-top-navigation" in PageFence.SEALED)
        assertTrue("form-action 'none'" in PageFence.SEALED)
    }

    @Test
    fun thePolicyFitsItsAttributeAndLeavesTheWebAlone() {
        assertFalse('"' in PageFence.POLICY || '"' in PageFence.NO_PEERS || "</" in PageFence.NO_PEERS)
        assertFalse("default-src" in PageFence.POLICY || "img-src" in PageFence.POLICY || "script-src" in PageFence.POLICY)
    }
}
