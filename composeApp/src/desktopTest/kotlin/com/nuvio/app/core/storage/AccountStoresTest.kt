package com.nuvio.app.core.storage

import com.nuvio.app.features.mdblist.MdbListScoresStorage
import com.nuvio.app.features.usenet.UsenetStartupReports
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Reads the sources, so that a new store or setting can't be forgotten by the clean-up of a sign-out. */
class AccountStoresTest {
    private val sources = listOf(File("src"), File("composeApp/src")).first(File::isDirectory)
    private val cleaner = source("androidMain", "PlatformLocalAccountDataCleaner.android.kt")

    /** Stores that get their name from others. */
    private val namesOfOthers = mapOf(
        "PlatformLocalAccountDataCleaner.android.kt" to emptySet(),
        "MdbListScoresStorage.android.kt" to
            setOf(MdbListScoresStorage.TITLES, MdbListScoresStorage.QUOTA, MdbListScoresStorage.SERVER_TITLES),
        "UsenetPreferences.android.kt" to setOf(UsenetStartupReports.PREFERENCES),
    )

    @Test
    fun everyStoreOfAndroidIsClearedOrStaysForAReason() {
        val used = mutableSetOf<String>()
        sources.listFiles().orEmpty().filter { it.name.startsWith("android") && !it.name.endsWith("Test") }
            .flatMap(::kotlinFiles).forEach { file ->
                val text = file.readText()
                Regex("""getSharedPreferences\(\s*([^,\s]+)\s*,""").findAll(text).map { it.groupValues[1] }.forEach { name ->
                    val constant = Regex("""val $name\s*=\s*("[^"]+")""").takeIf { !name.startsWith('"') }?.find(text)
                    val literal = constant?.groupValues?.get(1) ?: name
                    if (literal.startsWith('"')) used += literal.trim('"')
                    else used += requireNotNull(namesOfOthers[file.name]) { "Which stores does ${file.name} open?" }
                }
            }
        val cleared = names("preferenceNames = listOf(")
        val kept = names("staysOnTheDevice = mapOf(")
        assertTrue(used.size > 60, "${used.size}")
        assertEquals(emptySet(), used - cleared - kept, "neither cleared nor kept")
        assertEquals(emptySet(), (cleared + kept) - used, "not a store")
        assertEquals(emptySet(), cleared intersect kept)
    }

    @Test
    fun everythingThatAProfileChangeReloadsIsCleared() {
        val cleared = Regex("""\b(\w+)\.(?:clear|reset|runAccountStorageWipe)\w*\(""").findAll(source("commonMain", "LocalAccountDataCleaner.kt"))
            .map { it.groupValues[1] }.toSet()
        // By MdbListTracker, which the registry clears, and by ProfileSettingsSync.
        val byOthers = setOf("MdbListSettingsRepository", "ProviderCredentialSync")
        val reloaded = listOf("ProfileRepository.kt", "ProfileSettingsSync.kt").flatMap { name ->
            Regex("""\b(\w+)\.onProfileChanged\(""").findAll(source("commonMain", name)).map { it.groupValues[1] }.toList()
        }.toSet()
        assertTrue(reloaded.size > 30, "${reloaded.size}")
        assertEquals(emptySet(), reloaded - cleared - byOthers)
    }

    private fun names(start: String): Set<String> =
        Regex("""^        "([^"]+)"""", RegexOption.MULTILINE)
            .findAll(cleaner.substringAfter(start).substringBefore("\n    )")).map { it.groupValues[1] }.toSet()

    private fun source(set: String, name: String) =
        kotlinFiles(File(sources, set)).single { it.name == name }.readText().replace("\r\n", "\n")

    private fun kotlinFiles(directory: File) = directory.walk().filter { it.extension == "kt" }.toList()
}
