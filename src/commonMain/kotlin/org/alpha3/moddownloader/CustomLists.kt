package org.alpha3.moddownloader

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.EncodeDefault
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okio.IOException
import org.alpha3.moddownloader.util.File
import org.alpha3.moddownloader.util.Log

/**
 * A mod list made in the app, as it is kept and shared: its mods, and [cfg], the lines of its load order, whose meaning is
 * up to the game's plugin ([ModDownloaderPlugin.newListOrder]). Nothing in it belongs to a device, so it can be shared.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class SharedModList(
    @EncodeDefault val format: String = CustomLists.FORMAT,
    /** The game's Nexus domain; a list without one is taken for this game's. */
    @EncodeDefault val game: String = ModDownloader.config.game.domain,
    val version: Int = 1,
    val name: String,
    val description: String = "",
    val mods: List<ModDesc> = emptyList(),
    val cfg: List<String> = emptyList(),
)

/**
 * The mod lists made in the app (created/<name>.json in the storage folder, [SharedModList]) and the Nexus mods added by
 * hand to other lists (added/<list>.json, the mods only). Both are kept in files of their own, so a sync of the plugins'
 * lists keeps them, and written to the database at once, so the downloader shows them straight away.
 */
object CustomLists {
    const val FORMAT = "alpha3-modlist"

    /** Where an added mod's archives unpack, under the mods folder. */
    private const val CATEGORY = "Nexus"

    private val createdDir get() = "$modStorage/created"
    private val addedDir get() = "$modStorage/added"
    private fun createdFile(name: String) = File(createdDir, "${fileSafe(name)}.json")
    private fun addedFile(name: String) = File(addedDir, "${fileSafe(name)}.json")
    private fun fileSafe(name: String) = name.replace(Regex("[/\\\\:*?\"<>|]"), "_")

    /** The names of the lists made in the app; changes when one is made, imported or deleted. */
    val created = mutableStateListOf<String>()

    /** Goes up on every change, for the screens that show the lists. */
    var revision by mutableIntStateOf(0)
        private set

    private fun changed() { revision++ }

    fun refresh() {
        val names = File(createdDir).listFiles { it.name.endsWith(".json") }.orEmpty()
            .mapNotNull { read(it)?.name }.sortedBy { it.lowercase() }
        created.clear()
        created.addAll(names)
        changed()
    }

    fun isCreated(name: String) = createdFile(name).isFile

    private fun read(file: File): SharedModList? = try {
        ModListManager.json.decodeFromString<SharedModList>(file.readText())
    } catch (e: Exception) {
        Log.e("CustomLists", "Could not read ${file.path}: ${e.message}")
        null
    }

    fun load(name: String): SharedModList? = createdFile(name).takeIf { it.isFile }?.let(::read)

    private fun save(list: SharedModList) {
        File(createdDir).mkdirs()
        createdFile(list.name).writeText(ModListManager.json.encodeToString(list))
        changed()
    }

    /** The mods of [list] that this file keeps: all of a list made in the app, the added ones of another list. */
    fun modsOf(list: String): List<ModDesc> = load(list)?.mods ?: try {
        val file = addedFile(list)
        if (file.isFile) ModListManager.json.decodeFromString<List<ModDesc>>(file.readText()) else emptyList()
    } catch (e: Exception) {
        Log.e("CustomLists", "Could not read the additions of $list: ${e.message}")
        emptyList()
    }

    private fun setMods(list: String, mods: List<ModDesc>) {
        val own = load(list)
        if (own != null) { save(own.copy(mods = mods)); return }
        val file = addedFile(list)
        if (mods.isEmpty()) file.delete() else {
            File(addedDir).mkdirs()
            file.writeText(ModListManager.json.encodeToString(mods))
        }
        changed()
    }

    /** Every list's mods, for the database load ([ModListManager.downloadAndParseModList]). */
    fun allForDatabase(): List<Pair<String, List<ModDesc>>> {
        val own = File(createdDir).listFiles { it.name.endsWith(".json") }.orEmpty().mapNotNull(::read).map { it.name to it.mods }
        val added = File(addedDir).listFiles { it.name.endsWith(".json") }.orEmpty().mapNotNull { file ->
            try {
                file.nameWithoutExtension to ModListManager.json.decodeFromString<List<ModDesc>>(file.readText())
            } catch (e: Exception) {
                null
            }
        }
        return own + added
    }

    // ---- lists

    /** Why [name] cannot be a new list's name, or null when it can. */
    fun nameProblem(name: String): String? = when {
        name.isBlank() -> "Give the list a name"
        name.length > 60 -> "The name is too long"
        name.contains('"') || name.contains('/') || name.contains('\\') -> "The name cannot contain \" / or \\"
        isCreated(name) -> "You already have a list called $name"
        name in ModListManager.availableLists -> "There already is a list called $name"
        else -> null
    }

    /** A new, empty list. */
    fun create(name: String, description: String = "") {
        nameProblem(name)?.let { throw IOException(it) }
        save(SharedModList(name = name, description = description, cfg = newOrder()))
        refresh()
    }

    private fun newOrder() = plugins.flatMap { it.newListOrder() }

    /** Deletes a list made in the app: its file, and its place in the database (mods no other list has go too). */
    suspend fun delete(name: String) = withContext(Dispatchers.IO) {
        createdFile(name).delete()
        val dao = ModDatabase.getDatabase().modDao()
        for (mod in dao.getModsByModList(name)) dropFromList(dao, mod, name)
        refresh()
    }

    private suspend fun dropFromList(dao: ModDao, mod: ModDesc, list: String) {
        val lists = mod.onLists - list
        if (lists.isEmpty()) dao.deleteMod(mod)
        else dao.insertOrReplace(listOf(mod.copy(
            onLists = lists,
            downloadInfo = mod.downloadInfo.map { it.copy(sourceLists = it.sourceLists - list) }.filter { it.sourceLists.isNotEmpty() },
        )))
    }

    // ---- mods

    /** The lists that [modId] is on, the plugins' included. */
    suspend fun listsOf(modId: Int): Set<String> = withContext(Dispatchers.IO) {
        ModDatabase.getDatabase().modDao().getModsByModId(modId.toString()).flatMap { it.onLists }.toSet()
    }

    /** True when [modId] is on [list] through this app (so it can be taken off again). */
    fun has(list: String, modId: Int) = modsOf(list).any { it.modId == modId.toString() }

    /** Puts [file] of [mod] on [list]: it downloads, unpacks and is enabled with the list's next run. */
    suspend fun add(list: String, mod: NexusBrowse.Mod, file: NexusBrowse.ModFile) = withContext(Dispatchers.IO) {
        val dao = ModDatabase.getDatabase().modDao()
        val fileId = file.fileId.toString()
        // A mod a site's list has already keeps its entry, and the very same file is downloaded and unpacked once
        val existing = dao.getModsByModId(mod.modId.toString()).firstOrNull()
        val reused = existing?.downloadInfo?.firstOrNull { it.nexusFileId == fileId || it.fileName == file.fileName }
        val info = (reused ?: DownloadInfo(
            fileName = file.fileName,
            nexusFileId = fileId,
            fileSize = file.sizeKb.toString(),
            extractTo = folderName(mod.name, mod.modId),
        )).let { portable(it) }.copy(sourceLists = listOf(list))
        val entry = (existing ?: ModDesc(
            modId = mod.modId.toString(),
            slug = "nexus-${mod.modId}",
            name = mod.name,
            author = mod.author.ifBlank { mod.uploader },
            description = mod.summary,
            url = mod.pageUrl,
            category = CATEGORY,
            galleryUrls = listOfNotNull(mod.pictureUrl),
        )).copy(onLists = listOf(list), downloadInfo = listOf(info))

        // One file per mod and list: picking another one replaces it
        setMods(list, modsOf(list).filter { it.modId != entry.modId } + entry)
        putInDatabase(dao, list, entry)
    }

    /** Writes [entry], which is on [list], to the database, next to what other lists have of the same mod. */
    private suspend fun putInDatabase(dao: ModDao, list: String, entry: ModDesc) {
        val current = dao.getModsBySlugs(listOf(entry.slug)).firstOrNull()
        if (current == null) {
            dao.insertOrReplace(listOf(entry))
            return
        }
        val info = entry.downloadInfo
        val others = current.downloadInfo
            .map { it.copy(sourceLists = it.sourceLists - list) }
            .filter { old -> old.sourceLists.isNotEmpty() && info.none { it.fileName == old.fileName } }
        val merged = info.map { new ->
            val old = current.downloadInfo.firstOrNull { it.fileName == new.fileName }
            (old ?: new).copy(sourceLists = (old?.sourceLists.orEmpty() - list + list).distinct())
        }
        dao.insertOrReplace(listOf(current.copy(onLists = (current.onLists + list).distinct(), downloadInfo = others + merged)))
    }

    /** Takes a mod that this app put on [list] off it again. */
    suspend fun remove(list: String, modId: Int) = withContext(Dispatchers.IO) {
        val id = modId.toString()
        val mods = modsOf(list)
        val entry = mods.firstOrNull { it.modId == id } ?: return@withContext
        setMods(list, mods.filter { it.modId != id })
        val dao = ModDatabase.getDatabase().modDao()
        dao.getModsBySlugs(listOf(entry.slug)).firstOrNull()?.let { dropFromList(dao, it, list) }
    }

    private fun folderName(name: String, modId: Int): String {
        val clean = name.replace(Regex("[^A-Za-z0-9 ._-]"), "").trim().replace(Regex("\\s+"), " ").take(60)
        return clean.ifBlank { "mod-$modId" }
    }

    /** A file entry without what belongs to this device or this account (an expiring link, sizes on disk). */
    private fun portable(info: DownloadInfo) = info.copy(
        directDownload = null,
        sourceLists = emptyList(),
        actions = emptyList(),
        actionsByList = emptyMap(),
        extractedSizeBytes = null,
        versions = emptyList(),
    )

    // ---- sharing

    /** [name] as a file to share: its mods and its load order. */
    fun export(name: String): String {
        val list = load(name) ?: throw IOException("No list called $name")
        val shared = list.copy(mods = list.mods.map { mod ->
            mod.copy(onLists = emptyList(), downloadInfo = mod.downloadInfo.map(::portable))
        })
        return ModListManager.json.encodeToString(shared)
    }

    /**
     * Makes a list from a shared file (see [export]). A list of the same name gets a number after it. Returns the
     * new list's name.
     */
    suspend fun import(text: String): String = withContext(Dispatchers.IO) {
        val shared = try {
            ModListManager.json.decodeFromString<SharedModList>(text)
        } catch (e: Exception) {
            throw IOException("This is not a mod list file (${e.message?.take(120)})")
        }
        if (shared.format != FORMAT) throw IOException("This is not a mod list file")
        if (!shared.game.equals(game.domain, ignoreCase = true)) throw IOException("This list is for another game (${shared.game}), not ${game.name}")
        var name = shared.name.trim().ifBlank { "Imported list" }
        if (nameProblem(name) != null) {
            var n = 2
            while (nameProblem("$name ($n)") != null) n++
            name = "$name ($n)"
        }
        val mods = shared.mods.map { mod ->
            mod.copy(onLists = listOf(name), downloadInfo = mod.downloadInfo.map { portable(it).copy(sourceLists = listOf(name)) })
        }
        save(shared.copy(name = name, mods = mods, cfg = shared.cfg.ifEmpty { newOrder() }))
        val dao = ModDatabase.getDatabase().modDao()
        for (mod in mods) putInDatabase(dao, name, mod)
        refresh()
        name
    }

    // ---- the load order

    /** Saves the load order of a list made in the app. */
    fun saveCfg(name: String, cfg: List<String>) {
        val list = load(name) ?: return
        save(list.copy(cfg = cfg))
    }
}
