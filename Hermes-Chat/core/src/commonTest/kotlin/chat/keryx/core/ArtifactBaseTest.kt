package chat.keryx.core

import chat.keryx.core.model.ArtifactBase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ArtifactBaseTest {
    @Test
    fun siblingsResolveInsideTheFolderOnly() {
        assertEquals("https://artifact.keryx.invalid/home/me/site/", ArtifactBase.baseUrl("/home/me/site/index.html"))
        assertNull(ArtifactBase.baseUrl("index.html"))
        val folder = ArtifactBase.folderOf("/home/me/site/index.html")!!
        val host = ArtifactBase.HOST
        assertEquals("/home/me/site/style.css", ArtifactBase.resolve(folder, host, "/home/me/site/style.css"))
        assertEquals("/home/me/site/img/a.png", ArtifactBase.resolve(folder, host, "/home/me/site/js/../img/a.png"))
        // Out of the folder, another host, or nothing at all: not answered.
        assertNull(ArtifactBase.resolve(folder, host, "/home/me/site/../secrets.txt"))
        assertNull(ArtifactBase.resolve(folder, host, "/etc/passwd"))
        assertNull(ArtifactBase.resolve(folder, "evil.example", "/home/me/site/style.css"))
        assertNull(ArtifactBase.resolve(folder, host, "/home/me/site"))
        // 2.19.1: hidden paths and file kinds a page never loads stay on the gateway.
        assertNull(ArtifactBase.resolve(folder, host, "/home/me/site/.env"))
        assertNull(ArtifactBase.resolve(folder, host, "/home/me/site/.hermes/config.json"))
        assertNull(ArtifactBase.resolve(folder, host, "/home/me/site/state.db"))
        assertNull(ArtifactBase.resolve(folder, host, "/home/me/site/id_rsa"))
        assertEquals("text/css", ArtifactBase.mimeOf("a/b.CSS"))
        assertEquals("application/octet-stream", ArtifactBase.mimeOf("noext"))
    }

    @Test
    fun aFileNamedForItsSecretIsNoAsset() {
        for (name in listOf("credentials.json", "my-token.txt", "api_keys.csv", "auth.json", "client.secret.json")) {
            assertNull(ArtifactBase.resolve("/w/site", ArtifactBase.HOST, "/w/site/$name"), name)
        }
        for (name in listOf("tokens.css", "author.json", "secretary.md", "data.json", "keyboard.js")) {
            assertEquals("/w/site/$name", ArtifactBase.resolve("/w/site", ArtifactBase.HOST, "/w/site/$name"))
        }
    }

    @Test
    fun notesAreDocumentsAndDataIsNot() {
        assertEquals(listOf("/w/notes.md", "/w/a.txt", "/w/other.html"), listOf("/w/notes.md", "/w/a.txt", "/w/other.html", "/w/data.json", "/w/t.csv", "/w/app.js").filter(ArtifactBase::isDocument))
    }
}
