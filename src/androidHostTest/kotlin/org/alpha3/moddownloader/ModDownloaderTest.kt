package org.alpha3.moddownloader

import androidx.compose.ui.graphics.Color
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import okio.Path.Companion.toPath
import org.alpha3.moddownloader.util.File
import org.alpha3.moddownloader.util.addCustomLog
import org.alpha3.moddownloader.util.getMessages
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModDownloaderTest {
    private val dir = Files.createTempDirectory("moddownloader").toFile()

    private class Host : ModDownloaderHost {
        override fun openNexusPage(url: String) {}
        override fun openSignIn(url: String) {}
        override fun openLink(url: String, label: String, fileName: String?) {}
        override fun debugLog(level: Char, tag: String, message: String, error: Throwable?) {}
        override fun log(message: String, color: Color) {}
    }

    private object Plugin : ModDownloaderPlugin() {
        var removed: String? = null
        override fun newListOrder() = listOf("Skyrim.esm")
        override fun deletedOnPurpose(): (String) -> Boolean = { it == removed }
    }

    /** An "archive" that is a text file with one path per line, each unpacked with its own path as contents. */
    private object Listing : ArchiveReader {
        override fun formatName(archive: String) = "listing"
        override fun list(archive: String) = File(archive).readLines().filter { it.isNotEmpty() }.map { ArchiveFile(it, false, it.length.toLong(), false) }
        override fun extract(archive: String, target: (ArchiveFile) -> String?, onFile: (ArchiveFile) -> Unit, onError: (String) -> Unit) =
            list(archive).forEach { item -> target(item)?.let { onFile(item); File(it).writeText(item.path) } }
    }

    @BeforeTest
    fun install() = ModDownloader.install(
        ModDownloaderConfig(
            game = ModGame("skyrimspecialedition", 1704, "Skyrim"),
            storageDir = { dir.path },
            preferences = PreferenceDataStoreFactory.createWithPath { "$dir/${System.nanoTime()}.preferences_pb".toPath() },
            database = { error("not needed") },
            host = Host(),
            plugins = listOf(Plugin),
            archives = Listing,
        )
    )

    @AfterTest
    fun clean() { dir.deleteRecursively() }

    @Test
    fun addressesAreTheGames() {
        assertEquals("https://www.nexusmods.com/skyrimspecialedition/mods/12", ModDownloader.nexusPage(12))
        assertEquals("https://api.nexusmods.com/v1/games/skyrimspecialedition/mods", nexusApi)
    }

    @Test
    fun modFolders() {
        val info = DownloadInfo(extractTo = "Folder")
        assertEquals("$dir/Mods/Nexus/Folder", ModDownloader.modFolder(ModDesc(slug = "a", category = "Nexus"), info))
        assertEquals("$dir/Mods/a", ModDownloader.modFolder(ModDesc(slug = "a"), DownloadInfo()))
    }

    @Test
    fun nxmLinks() {
        val link = NxmLink.parse("nxm://skyrimspecialedition/mods/3/files/4?key=a%2Bb&expires=5&user_id=6")
        assertEquals(NxmLink("skyrimspecialedition", "3", "4", "a+b", "5", "6"), link)
        assertNull(NxmLink.parse("nxm://skyrimspecialedition/collections/3"))
        assertNull(NxmLink.parse("https://example.org"))
    }

    @Test
    fun gitLabProjects() {
        assertEquals("group" to "mod", gitLabProject("https://gitlab.com/group/mod"))
        assertEquals("group" to "mod", gitLabProject("https://group.gitlab.io/mod/"))
        assertEquals("group" to "mod", gitLabProject("https://group.gitlab.io/mod/?a=b#c"))
    }

    @Test
    fun resetTimes() {
        assertEquals(1_753_329_600_000, parseResetTime("2025-07-24 04:00:00 +0000"))
        assertNull(parseResetTime("soon"))
    }

    /** The actions of a list are kept as they are, also in rows written before they were a plugin's. */
    @Test
    fun actionsAreKept() {
        val json = """[{"file_name":"a.7z","source_lists":["l"],"actionsByList":{"l":[{"action":"remove","path":"x"}]}}]"""
        val info = Converters().toDownloadInfoList(json).single()
        assertEquals("x", info.actionsFor("l").single()["path"]?.jsonPrimitive?.content)
        assertEquals(json, Converters().fromDownloadInfoList(listOf(info)))
    }

    @Test
    fun ownLists() {
        CustomLists.create("Mine")
        assertEquals(listOf("Skyrim.esm"), CustomLists.load("Mine")?.cfg)
        assertEquals(listOf("Mine"), CustomLists.created.toList())
        assertTrue(CustomLists.nameProblem("Mine") != null)
        assertTrue(CustomLists.export("Mine").contains("\"game\": \"skyrimspecialedition\""))
        // A list shared before the game was written in it
        assertEquals("skyrimspecialedition", ModListManager.json.decodeFromString<SharedModList>("""{"name":"Old"}""").game)
        val other = """{"format":"alpha3-modlist","game":"morrowind","name":"Other"}"""
        assertFailsWith<okio.IOException> { runBlocking { CustomLists.import(other) } }
    }

    @Test
    fun unpacking() {
        val archive = File("$dir/mod.7z").apply { writeText("textures/a.dds\n../escape.txt\n/etc/x\nreadme.txt") }
        val unpacked = mutableListOf<String>()
        fun unpack(): Boolean {
            unpacked.clear()
            var done = false
            ZipUtils.nativeExtract(archive.path, "$dir/out", object : ZipUtils.NameProgressListener {
                override fun onStart() {}
                override fun onGetFileNum(num: Int) {}
                override fun onProgressUpdate(fileName: String, fileSize: Long) { unpacked += fileName }
                override fun onCompleted() { done = true }
                override fun onError(error: String) = throw AssertionError(error)
            })
            return done
        }
        assertTrue(unpack())
        // What climbs out of the mod's folder is left out
        assertEquals(listOf("textures/a.dds", "readme.txt"), unpacked.toList())
        assertFalse(File("$dir/escape.txt").exists())

        // Unpacked already: nothing to do, also when a plugin says a missing file was deleted on purpose
        archive.writeText("textures/a.dds\nreadme.txt")
        assertTrue(unpack()); assertTrue(unpacked.isEmpty())
        File("$dir/out/readme.txt").delete()
        Plugin.removed = "$dir/out/readme.txt"
        assertTrue(unpack()); assertTrue(unpacked.isEmpty())
        Plugin.removed = null
        assertTrue(unpack()); assertEquals(2, unpacked.size)
    }

    @Test
    fun logLinesAreKept() {
        addCustomLog("hello")
        assertEquals("hello", getMessages().last())
    }
}
