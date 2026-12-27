package com.nuvio.app.features.translation

import com.nuvio.app.core.storage.DesktopStorage
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopTranslatorTest {
    private val unavailable: (String, Path, Long, String) -> Unit = { _, _, _, _ -> throw IOException("offline") }

    private fun <T> withFolder(block: (Path) -> T): T {
        val dir = Files.createTempDirectory("nuvio-translation")
        try {
            return block(dir)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private fun translator(dir: Path, download: (String, Path, Long, String) -> Unit) =
        DesktopTranslator(dir.resolve("translation"), DesktopStorage.Store(dir.resolve("settings.properties")), download = download)

    @Test
    fun everyListedPackIsPinnedAndReadable() {
        assertEquals(114, TranslationPack.all.size)
        TranslationPack.all.forEach { pack ->
            assertTrue(pack.files.all { it.sha256.length == 64 && it.size > 0 && Regex("[A-Za-z0-9._-]+").matches(it.name) }, pack.folder)
            assertFalse("null" in pack.config() || "- \n" in pack.config(), pack.folder)
        }
        assertEquals(listOf("ml" to "en"), TranslationPack.chain("ml", "en")?.map { it.from to it.to })
        assertEquals(listOf("pt" to "en", "en" to "de"), TranslationPack.chain("pt", "de")?.map { it.from to it.to })
        assertNull(TranslationPack.chain("en", "xx"))
    }

    @Test
    fun withoutItsPacksItFailsAndLeavesNothingHalfThere() = withFolder { dir ->
        runBlocking {
            val offline = translator(dir, unavailable)
            assertFalse(offline.isReady("ml", "en"))
            assertFailsWith<IOException> { offline.prepare("ml", "en") }
            assertFalse(offline.isReady("ml", "en"))
        }
    }

    /** The real translator with real packs; on the build server only (NUVIO_TRANSLATION_LIVE). */
    @Test
    fun theRealTranslatorTranslatesAndWorksOffline() = withFolder { dir ->
        assumeTrue(System.getenv("NUVIO_TRANSLATION_LIVE") == "true")
        runBlocking {
            val online = translator(dir, ::downloadPinned)
            val malayalam = "ഇത് വളരെ നല്ല സിനിമയാണ്. 😍\nഎനിക്ക് ഇഷ്ടപ്പെട്ടു!"
            online.prepare("ml", "en")
            val english = online.translate(malayalam, "ml", "en")
            println("LIVE ml>en: $english")
            assertTrue(Regex("(?i)good|great|nice").containsMatchIn(english) && Regex("(?i)movie|film").containsMatchIn(english), english)
            assertTrue(" 😍\n" in english, english)
            val mixed = online.translate("Super movie! ഇത് വളരെ നല്ല സിനിമയാണ്.", "ml", "en")
            println("LIVE mixed: $mixed")
            assertTrue(Regex("(?i)good|great|nice").containsMatchIn(mixed), mixed)
            // A pack that arrives while the program runs, and two packs in a row.
            online.prepare("pt", "de")
            val german = online.translate("Este filme é muito bom.", "pt", "de")
            println("LIVE pt>de: $german")
            assertTrue("Film" in german, german)

            val offline = translator(dir, unavailable)
            assertTrue(offline.isReady("ml", "en"))
            offline.prepare("ml", "en")
            assertEquals(english, offline.translate(malayalam, "ml", "en"))
            assertTrue(offline.translate("സിനിമ കൊള്ളാം.", "ml", "en").isNotBlank())
            assertFailsWith<IOException> { offline.prepare("fr", "en") }
            online.close()
            offline.close()
        }
    }

    @Test
    fun aDownloadThatStopsHalfwayFailsInsteadOfWaiting() {
        val dir = java.nio.file.Files.createTempDirectory("stalled-download")
        java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { server ->
            val sender = Thread {
                runCatching {
                    val socket = server.accept()
                    socket.getOutputStream().run {
                        write("HTTP/1.1 200 OK\r\nContent-Length: 1000\r\n\r\nhalf".toByteArray())
                        flush()
                    }
                    Thread.sleep(20_000)
                }
            }.apply { isDaemon = true; start() }
            try {
                val target = dir.resolve("pack.bin")
                assertFailsWith<java.io.IOException> {
                    downloadPinned("http://127.0.0.1:${server.localPort}/pack", target, 1000, "", java.time.Duration.ofMillis(800))
                }
                assertTrue(sender.isAlive, "it did not wait for the sender")
                assertTrue(dir.toFile().list().orEmpty().isEmpty())
            } finally {
                sender.interrupt()
                dir.toFile().deleteRecursively()
            }
        }
    }
}
