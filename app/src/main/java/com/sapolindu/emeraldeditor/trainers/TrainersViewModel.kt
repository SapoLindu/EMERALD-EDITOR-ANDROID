package com.sapolindu.emeraldeditor.trainers

import android.app.Application
import java.util.concurrent.ConcurrentHashMap
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import android.media.MediaPlayer
import android.net.Uri
import java.io.File
import android.provider.DocumentsContract as D
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*

class TrainersViewModel(app: Application) : AndroidViewModel(app) {
    private val cr = app.contentResolver
    private lateinit var tree: Uri

    var blocks by mutableStateOf(listOf<Block>()); private set
    var lists by mutableStateOf(mapOf<String, List<String>>()); private set
    var draft by mutableStateOf<Block?>(null)
    var original by mutableStateOf<Block?>(null); private set
    var busy by mutableStateOf(false); private set
    var message by mutableStateOf("")

    private fun doc(id: String) = D.buildDocumentUriUsingTree(tree, id)

    /** nome -> (documentId, ehPasta) */
    private fun children(id: String): Map<String, Pair<String, Boolean>> {
        val out = linkedMapOf<String, Pair<String, Boolean>>()
        val cols = arrayOf(D.Document.COLUMN_DOCUMENT_ID, D.Document.COLUMN_DISPLAY_NAME, D.Document.COLUMN_MIME_TYPE)
        cr.query(D.buildChildDocumentsUriUsingTree(tree, id), cols, null, null, null)?.use {
            while (it.moveToNext()) out[it.getString(1)] = it.getString(0) to (it.getString(2) == D.Document.MIME_TYPE_DIR)
        }
        return out
    }

    private fun find(path: String): String? =
        path.split('/').fold(D.getTreeDocumentId(tree) as String?) { id, n -> id?.let { children(it)[n]?.first } }

    private fun read(id: String) = cr.openInputStream(doc(id))!!.use { it.readBytes() }
    private fun write(id: String, b: ByteArray) = cr.openOutputStream(doc(id), "wt")!!.use { it.write(b) }

    /** UTF-8 estrito: nao regravar um arquivo que seria corrompido. */
    private fun text(b: ByteArray) = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString()

    private fun run(work: suspend () -> Unit) {
        busy = true
        viewModelScope.launch {
            try { work() } catch (e: Exception) { message = e.message ?: e.javaClass.simpleName }
            busy = false
        }
    }

    fun load(uri: Uri) = run {
        tree = uri
        stop()
        varsReset()
        speechReset()
        draft = null
        message = ""
        blocks = emptyList()
        blocks = withContext(Dispatchers.IO) {
            val dir = find("src/data") ?: error("Pasta src/data não encontrada.")
            children(dir).filterKeys { it.endsWith(".party") && it != "battle_partners.party" }
                .flatMap { (name, n) -> parseParty(name, text(read(n.first))) }
        }
        if (blocks.isEmpty()) message = "Nenhum trainer em src/data/*.party."
        lists = withContext(Dispatchers.IO) {
            extraLists() + listOf("species" to "SPECIES_", "items" to "ITEM_", "moves" to "MOVE_", "abilities" to "ABILITY_")
                .associate { (f, p) ->
                    f to (find("include/constants/$f.h")?.let { constNames(String(read(it)), p) } ?: emptyList())
                }
        }
    }

    fun reload() { load(tree) }

    private var pics = mapOf<String, String>() // "front/aquagruntm" -> documentId
    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    private fun textAt(path: String) = find(path)?.let { String(read(it)) }.orEmpty()

    var levelUp = mapOf<String, List<Pair<Int, String>>>(); private set
    var teachable = mapOf<String, List<Pair<Int, String>>>(); private set

    var aiFlags = listOf<AiFlag>(); private set

    var songs = listOf<String>(); private set
    var encounterNames = listOf<String>(); private set
    var approach = mapOf<String, String>(); private set
    var overrides by mutableStateOf(Overrides()); private set
    var musicHooked = true; private set
    var musicStatus by mutableStateOf("")
    private var player: MediaPlayer? = null

    private fun loadMusic() {
        songs = Regex("""#define\s+(MUS_\w+)""").findAll(textAt("include/constants/songs.h"))
            .map { it.groupValues[1] }.filter { it != "MUS_NONE" }.distinct().toList()
        encounterNames = constNames(textAt("include/constants/trainers.h"), "TRAINER_ENCOUNTER_MUSIC_")
        approach = Regex("""\[TRAINER_ENCOUNTER_MUSIC_(\w+)]\s*=\s*(MUS_\w+)""")
            .findAll(textAt("src/data/trainer_approach_music.h"))
            .associate { aiNorm(it.groupValues[1]) to it.groupValues[2] }
        overrides = parseOverrides(textAt("src/data/trainer_battle_music.h"))
        musicHooked = listOf("src/battle_setup.c", "src/pokemon.c", "src/battle_main.c")
            .any { "trainer_battle_music.h" in textAt(it) }
    }

    fun stop() {
        player?.release()
        player = null
        musicStatus = "parado"
    }

    /** Previa pelo MIDI do projeto, com o sintetizador do Android. */
    fun play(song: String) {
        stop()
        if (song.isEmpty()) { musicStatus = "sem música definida"; return }
        viewModelScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val name = "${song.lowercase()}.mid"
                    val id = find("sound/songs/midi/$name") ?: error("Não achei sound/songs/midi/$name")
                    File(getApplication<Application>().cacheDir, "preview.mid").apply { writeBytes(read(id)) }
                }
                player?.release()
                player = MediaPlayer().apply {
                    setDataSource(file.path)
                    setOnCompletionListener { musicStatus = "parado" }
                    prepare()
                    start()
                }
                musicStatus = "tocando $song"
            } catch (e: Exception) {
                musicStatus = e.message ?: "Não consegui tocar."
            }
        }
    }

    override fun onCleared() { player?.release() }

    /** Grava na hora as musicas proprias deste trainer (vazio = remove). */
    fun saveMusic(trainer: String, encounter: String, battle: String) {
        run {
            check(listOf(encounter, battle).all { it.isEmpty() || it in songs }) { "Escolha uma música MUS_ da tabela." }
            overrides = withContext(Dispatchers.IO) {
                val dir = find("src/data") ?: error("Pasta src/data não encontrada.")
                val existing = children(dir)["trainer_battle_music.h"]?.first
                val old = existing?.let { read(it) }
                val oldText = old?.let { text(it) }.orEmpty()
                check(old == null || "AUTO-GERADO" in oldText) { "trainer_battle_music.h não foi gerado pela ferramenta; não vou sobrescrever." }
                val now = parseOverrides(oldText)
                fun Map<String, String>.with(v: String) = if (v.isEmpty()) this - trainer else this + (trainer to v)
                val new = Overrides(now.battle.with(battle), now.encounter.with(encounter))
                fun create(name: String) = D.getDocumentId(D.createDocument(cr, doc(dir), "application/octet-stream", name)!!)
                if (old != null && "trainer_battle_music.h.bak" !in children(dir)) write(create("trainer_battle_music.h.bak"), old)
                write(existing ?: create("trainer_battle_music.h"), formatOverrides(new).toByteArray())
                new
            }
            message = "Músicas próprias salvas em trainer_battle_music.h."
        }
    }

    private fun loadLearnsets() {
        loadMusic()
        aiFlags = parseAi(textAt("include/constants/battle_ai.h"))
        val gens = find("src/data/pokemon/level_up_learnsets")?.let { children(it) }.orEmpty()
        val config = Regex("""P_LVL_UP_LEARNSETS\s+GEN_(\d)""").find(textAt("include/config/pokemon.h"))?.groupValues?.get(1)
        val file = gens["gen_$config.h"]
            ?: gens.filterKeys { it.matches(Regex("gen_\\d\\.h")) }.maxByOrNull { it.key }?.value
        val text = if (file != null) String(read(file.first)) else textAt("src/data/pokemon/level_up_learnsets.h")
        levelUp = parseLearnsets(text, "LevelUp")
        teachable = parseLearnsets(textAt("src/data/pokemon/teachable_learnsets.h"), "Teachable")
    }

    private fun extraLists(): Map<String, List<String>> {
        val index = mutableMapOf<String, String>()
        fun names(kind: String): List<String> {
            val files = find("graphics/trainers/${kind}_pics")?.let { children(it) }.orEmpty()
            return files.filterKeys { it.endsWith(".png") }.map { (file, n) ->
                val base = file.removeSuffix(".png")
                index["$kind/${norm(base)}"] = n.first
                base.split('_').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
            }.sorted()
        }
        val front = names("front")
        val back = names("back")
        pics = index
        loadLearnsets()
        dirs.clear()
        icons.clear()
        val battle = textAt("include/constants/battle.h")
        // status tambem podem vir da macro STARTING_STATUS_DEFINITIONS: F(NOME, ...)
        val macro = battle.substringAfter("STARTING_STATUS_DEFINITIONS(", "").substringBefore("\n\n")
        val status = Regex("""\bF\(\s*([A-Z0-9_]+)""").findAll(macro)
            .map { "#define STARTING_STATUS_" + it.groupValues[1] }.joinToString("\n")
        return mapOf(
            "front" to front,
            "back" to back,
            "balls" to constNames(textAt("include/constants/pokeball.h"), "BALL_").filterNot { it == "Random" || it == "Strange" },
            "classes" to constNames(textAt("include/constants/trainers.h"), "TRAINER_CLASS_"),
            "status" to constNames(battle + "\n" + status, "STARTING_STATUS_").filterNot { it.startsWith("Definitions") },
        )
    }

    suspend fun image(kind: String, name: String): ImageBitmap? = withContext(Dispatchers.IO) {
        pics["$kind/${norm(name)}"]?.let { decode(it) }
    }

    private fun decode(id: String): ImageBitmap? =
        runCatching {
            val bytes = read(id)
            val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            // back pics sao tiras verticais: mostra o 1o quadro. A cor do canto vira transparente.
            val w = src.width
            val h = minOf(src.height, w)
            val px = IntArray(w * h)
            src.getPixels(px, 0, w, 0, 0, w, h)
            val bg = px[0]
            for (i in px.indices) if (px[i] == bg) px[i] = 0
            Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
        }.getOrNull()

    private val dirs = ConcurrentHashMap<String, Map<String, Pair<String, Boolean>>>()
    private val icons = ConcurrentHashMap<String, ImageBitmap>()

    /** "Vulpix Alola" -> graphics/pokemon/vulpix/alola/icon.png (ou o icone da forma base). */
    suspend fun icon(species: String): ImageBitmap? = withContext(Dispatchers.IO) {
        icons[species]?.let { return@withContext it }
        runCatching {
            fun list(id: String) = dirs.getOrPut(id) { children(id) }
            val words = species.removePrefix("SPECIES_").lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
            var dir = find("graphics/pokemon")!!
            var best: String? = null
            var i = 0
            while (i < words.size) {
                val end = (words.size downTo i + 1).firstOrNull { list(dir)[words.subList(i, it).joinToString("_")]?.second == true } ?: break
                dir = list(dir).getValue(words.subList(i, end).joinToString("_")).first
                list(dir)["icon.png"]?.let { best = it.first }
                i = end
            }
            best?.let { decode(it) }?.also { icons[species] = it }
        }.getOrNull()
    }

    fun createClass(ref: String, name: String, display: String) {
        run {
            withContext(Dispatchers.IO) {
                val nodes = linkedMapOf<String, Pair<String, String>>() // caminho -> (id, pasta)
                for (dir in listOf("include/constants", "src", "src/data")) {
                    val dirId = find(dir) ?: continue
                    for ((n, node) in children(dirId)) {
                        val wanted = if (dir == "include/constants") n == "trainers.h" else n.endsWith(".c") || n.endsWith(".h")
                        if (wanted && !node.second) nodes["$dir/$n"] = node.first to dirId
                    }
                }
                val old = nodes.mapValues { read(it.value.first) }
                val changed = addClass(old.mapValues { text(it.value) }, ref, name, display)
                for (path in changed.keys) {
                    val dirId = nodes.getValue(path).second
                    val bak = path.substringAfterLast('/') + ".bak"
                    if (bak !in children(dirId)) {
                        write(D.getDocumentId(D.createDocument(cr, doc(dirId), "application/octet-stream", bak)!!), old.getValue(path))
                    }
                }
                try {
                    changed.forEach { (p, t) -> write(nodes.getValue(p).first, t.toByteArray()) }
                } catch (e: Exception) {
                    changed.keys.forEach { write(nodes.getValue(it).first, old.getValue(it)) }
                    throw e
                }
            }
            lists = lists + withContext(Dispatchers.IO) { extraLists() }
            val title = name.trim().lowercase().split(Regex("[^a-z0-9]+")).joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
            draft = draft?.let { d -> d.copy(parts = listOf(d.parts[0].set("Class", title)) + d.parts.drop(1)) }
            message = "Classe criada. Salve o trainer para usá-la."
        }
    }
    // ---------------- Variações (src/data/trainer_var_mons.json + trainer_var_mons.h) ----------------
    var varDisk by mutableStateOf<VarData>(emptyMap()); private set
    var varWork by mutableStateOf<VarData>(emptyMap()); private set
    var varInfo by mutableStateOf(VarInfo()); private set
    var varClip by mutableStateOf<List<VarEntry>>(emptyList()); private set
    var varClipFrom by mutableStateOf(""); private set
    private var incFiles: List<Pair<String, String>>? = null
    private var incText: String? = null

    private fun varsReset() {
        varDisk = emptyMap(); varWork = emptyMap(); varInfo = VarInfo()
        incFiles = null; incText = null
    }

    /** (caminho, documentId) de todo .h em include/ (so quando precisa: a pasta e grande). */
    private fun includeFiles(): List<Pair<String, String>> {
        incFiles?.let { return it }
        val out = mutableListOf<Pair<String, String>>()
        fun walk(id: String, path: String) {
            for ((n, c) in children(id)) {
                if (c.second) walk(c.first, "$path/$n") else if (n.endsWith(".h")) out += "$path/$n" to c.first
            }
        }
        find("include")?.let { walk(it, "include") }
        return out.sortedBy { it.first }.also { incFiles = it }
    }

    private fun allInclude(): String {
        incText?.let { return it }
        return includeFiles().joinToString("\n") { runCatching { String(read(it.second)) }.getOrDefault("") }.also { incText = it }
    }

    /** (caminho, documentId, texto) do arquivo com #define VARS_END. */
    private fun findVarsFile(): Triple<String, String, String>? {
        val rx = Regex("(?m)^[ \\t]*#define[ \\t]+VARS_END\\b")
        val usual = "include/constants/vars.h"
        find(usual)?.let { id ->
            val t = text(read(id))
            if (rx.containsMatchIn(t)) return Triple(usual, id, t)
        }
        for ((path, id) in includeFiles()) {
            if (path == usual) continue
            val t = runCatching { text(read(id)) }.getOrNull() ?: continue
            if (rx.containsMatchIn(t)) return Triple(path, id, t)
        }
        return null
    }

    private fun varConsts(): VarConsts {
        fun set(key: String, prefix: String) = lists[key].orEmpty().mapTo(HashSet()) { prefix + it.uppercase().replace(' ', '_') }
        fun tmonBody(): String {
            find("include/data.h")?.let { id -> TMON_REGEX.find(String(read(id)))?.let { return it.groupValues[1] } }
            for ((_, id) in includeFiles()) TMON_REGEX.find(String(read(id)))?.let { return it.groupValues[1] }
            return ""
        }
        val usual = listOf("include/data.h", "include/constants/trainers.h", "include/constants/battle.h", "include/constants/pokemon.h")
        val hasSymbol = { s: String ->
            val rx = Regex("\\b$s\\b")
            usual.any { p -> find(p)?.let { rx.containsMatchIn(String(read(it))) } == true } || rx.containsMatchIn(allInclude())
        }
        return VarConsts(
            set("species", "SPECIES_"), set("items", "ITEM_"), set("moves", "MOVE_"), set("abilities", "ABILITY_"),
            VAR_NATURES.mapTo(HashSet()) { "NATURE_" + it.uppercase() }, tmonBody(), hasSymbol,
        )
    }

    private fun backupOnce(dirId: String, name: String, bytes: ByteArray) {
        val bak = "$name.bak"
        if (bak !in children(dirId)) write(D.getDocumentId(D.createDocument(cr, doc(dirId), "application/octet-stream", bak)!!), bytes)
    }

    private fun putFile(dirId: String, name: String, bytes: ByteArray) {
        val id = children(dirId)[name]?.first
            ?: D.getDocumentId(D.createDocument(cr, doc(dirId), "application/octet-stream", name)!!)
        write(id, bytes)
    }

    /** Mantem o fim de linha do arquivo que ja existia. */
    private fun eolLike(old: ByteArray?, new: String) =
        if (old != null && "\r\n" in String(old)) new.replace("\n", "\r\n") else new

    /** Quantos Pokemon tem o time dessa dificuldade (o rascunho aberto vale; sem a dificuldade, usa o Normal). */
    private fun monCount(tid: String, diff: String): Int {
        fun size(b: Block) = b.parts.size - 1
        val d = draft
        if (d != null && d.id == tid && d.difficulty() == diff) return size(d)
        blocks.firstOrNull { it.id == tid && it.difficulty() == diff }?.let { return size(it) }
        if (d != null && d.id == tid && d.difficulty() == "Normal") return size(d)
        return blocks.firstOrNull { it.id == tid && it.difficulty() == "Normal" }?.let { size(it) } ?: 0
    }

    fun varsEnsureLoaded() { if (!varInfo.tried) run { loadVars() } }

    private suspend fun loadVars() {
        try {
            val (data, info) = withContext(Dispatchers.IO) {
                var err = ""
                var data: VarData = emptyMap()
                val json = find("src/data")?.let { children(it)["trainer_var_mons.json"]?.first }
                if (json != null) {
                    try { data = parseVarJson(text(read(json))) } catch (e: Exception) { err = e.message ?: e.javaClass.simpleName }
                }
                val vars = try { findVarsFile() } catch (e: Exception) {
                    if (err.isEmpty()) err = "Não consegui ler o vars.h: ${e.message}"
                    null
                }
                data to VarInfo(true, err, vars?.let { varsDefined(it.third) }.orEmpty(), vars?.let { varsExisting(it.third) }.orEmpty())
            }
            varDisk = data
            varInfo = info
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // marca como tentado: senao a aba ficaria tentando de novo, em loop
            varInfo = VarInfo(true, "Não consegui ler as variações: ${e.message ?: e.javaClass.simpleName}.")
        }
    }

    /** Cria VAR_TRAINER_MON_01..25 em vars.h e sobe o VARS_END (com .bak). */
    fun varsCreateAll() {
        run {
            val log = withContext(Dispatchers.IO) {
                val (path, id, old) = findVarsFile() ?: throw VarError("não achei o arquivo com #define VARS_END em include/")
                val (new, log) = varsCreateText(old) { allInclude() }
                if (new != old) {
                    val dir = find(path.substringBeforeLast('/')) ?: error("Pasta de $path não encontrada.")
                    backupOnce(dir, path.substringAfterLast('/'), read(id))
                    write(id, new.toByteArray())
                }
                log
            }
            message = log.last()
            loadVars()
        }
    }

    fun varList(tid: String, diff: String): List<VarEntry> = (varWork[tid] ?: varDisk[tid]).orEmpty()[diff].orEmpty()

    fun varSet(tid: String, diff: String, list: List<VarEntry>) {
        val base = varWork[tid] ?: varDisk[tid].orEmpty()
        varWork = varWork + (tid to (base + (diff to list)))
    }

    fun varsDirty(tid: String): Boolean {
        val w = varWork[tid] ?: return false
        return varTrainerKey(w) != varTrainerKey(varDisk[tid])
    }

    fun varDiscard(tid: String) { varWork = varWork - tid }
    fun varUsage() = varUsageOf(varDisk, varWork)
    fun varClipSet(list: List<VarEntry>, from: String) { varClip = list; varClipFrom = from }

    /** Valida e grava as variacoes deste trainer (todas as dificuldades) no .json e no .h. */
    fun varsSave(tid: String) {
        run {
            check(varInfo.error.isEmpty()) { varInfo.error }
            if (!varsDirty(tid)) { message = "Nenhuma alteração nas variações de $tid."; return@run }
            val names = (varInfo.defined + varInfo.existing).toSet()
            val work = varWork.getValue(tid)
            val (nd, rows, warns) = withContext(Dispatchers.IO) {
                val consts = varConsts()
                val norm = varValidate(consts, work, names) { monCount(tid, it) }
                val nd = if (norm.isEmpty()) varDisk - tid else varDisk + (tid to norm)
                val dir = find("src/data") ?: error("Pasta src/data não encontrada.")
                val kids = children(dir)
                val oldH = kids["trainer_var_mons.h"]?.first?.let { read(it) }
                check(oldH == null || "AUTO-GERADO" in text(oldH)) {
                    "trainer_var_mons.h existe mas não foi gerado pela ferramenta (sem a marca AUTO-GERADO); não vou sobrescrever."
                }
                val warns = mutableListOf<String>()
                val (hdr, rows) = varGenHeader(consts, nd, warns)
                val oldJ = kids["trainer_var_mons.json"]?.first?.let { read(it) }
                oldJ?.let { backupOnce(dir, "trainer_var_mons.json", it) }
                oldH?.let { backupOnce(dir, "trainer_var_mons.h", it) }
                putFile(dir, "trainer_var_mons.json", eolLike(oldJ, varDataToJson(nd)).toByteArray())
                try {
                    putFile(dir, "trainer_var_mons.h", eolLike(oldH, hdr).toByteArray())
                } catch (e: Exception) {
                    if (oldJ != null) putFile(dir, "trainer_var_mons.json", oldJ)
                    throw e
                }
                Triple(nd, rows, warns)
            }
            varDisk = nd
            varWork = varWork - tid
            message = "Variações de $tid salvas: $rows no .h" + if (warns.isEmpty()) "" else " (avisos: " + warns.joinToString(" | ") + ")"
        }
    }

    // ---------------- Falas (trainerbattle_* em data/**/*.pory|.inc) ----------------
    private class Script(val id: String, val dirId: String, val name: String, val modified: Long, var parsed: PhFile)

    private var scripts = sortedMapOf<String, Script>() // caminho -> arquivo ja analisado
    private var scriptsRead = false
    var speechTrainer by mutableStateOf(""); private set
    var speechCards by mutableStateOf<List<PhCard>>(emptyList()); private set
    var speechError by mutableStateOf(""); private set
    var speechStatus by mutableStateOf(""); private set
    private var speechDrafts by mutableStateOf(mapOf<String, String>()) // "TRAINER|chave" -> texto editado

    private fun speechReset() {
        scripts = sortedMapOf(); scriptsRead = false
        speechTrainer = ""; speechCards = emptyList(); speechError = ""; speechStatus = ""; speechDrafts = emptyMap()
    }

    fun speechText(tid: String, f: PhField) = speechDrafts["$tid|${f.key}"] ?: f.text
    fun speechChanged(tid: String, f: PhField) = "$tid|${f.key}" in speechDrafts
    fun speechDirty(tid: String) = speechDrafts.keys.any { it.startsWith("$tid|") }
    fun speechDiscard(tid: String) { speechDrafts = speechDrafts.filterKeys { !it.startsWith("$tid|") } }

    fun speechEdit(tid: String, f: PhField, value: String) {
        val key = "$tid|${f.key}"
        speechDrafts = if (value == f.text) speechDrafts - key else speechDrafts + (key to value)
    }

    private class Entry(val path: String, val id: String, val dirId: String, val name: String, val modified: Long)

    /** Todos os .pory e .inc de data/, com a data de modificacao. */
    private suspend fun walkData(io: CoroutineDispatcher): List<Entry> = coroutineScope {
        val cols = arrayOf(
            D.Document.COLUMN_DOCUMENT_ID, D.Document.COLUMN_DISPLAY_NAME,
            D.Document.COLUMN_MIME_TYPE, D.Document.COLUMN_LAST_MODIFIED,
        )
        fun list(dirId: String, path: String): Pair<List<Pair<String, String>>, List<Entry>> {
            val dirs = mutableListOf<Pair<String, String>>()
            val files = mutableListOf<Entry>()
            cr.query(D.buildChildDocumentsUriUsingTree(tree, dirId), cols, null, null, null)?.use {
                while (it.moveToNext()) {
                    val id = it.getString(0)
                    val name = it.getString(1)
                    if (it.getString(2) == D.Document.MIME_TYPE_DIR) dirs += id to "$path/$name"
                    else if (name.endsWith(".pory") || name.endsWith(".inc")) {
                        files += Entry("$path/$name", id, dirId, name, it.getLong(3))
                    }
                }
            }
            return dirs to files
        }
        var level = listOf((find("data") ?: error("Pasta data não encontrada.")) to "data")
        val out = mutableListOf<Entry>()
        while (level.isNotEmpty()) {
            val results = level.map { (id, path) -> async(io) { list(id, path) } }.awaitAll()
            level = results.flatMap { it.first }
            results.forEach { out += it.second }
        }
        out
    }

    /** Le os scripts (so os que mudaram desde a ultima vez). E a parte demorada. */
    private suspend fun readScripts() {
        @OptIn(ExperimentalCoroutinesApi::class)
        val io = Dispatchers.IO.limitedParallelism(8)
        speechStatus = "Procurando scripts em data/…"
        val entries = withContext(io) { walkData(io) }.associateBy { it.path }
        val paths = phScriptFiles(entries.keys)
        var done = 0
        val old = scripts
        val fresh = sortedMapOf<String, Script>()
        for (chunk in paths.chunked(40)) {
            speechStatus = "Lendo scripts… $done/${paths.size} (só a primeira vez demora)"
            coroutineScope {
                chunk.map { path ->
                    async(io) {
                        val e = entries.getValue(path)
                        val cached = old[path]?.takeIf { it.id == e.id && it.modified == e.modified && e.modified > 0 }
                        path to Script(
                            e.id, e.dirId, e.name, e.modified,
                            cached?.parsed ?: phParse(String(read(e.id)).replace("\r\n", "\n")),
                        )
                    }
                }.awaitAll()
            }.forEach { fresh[it.first] = it.second }
            done += chunk.size
        }
        scripts = fresh
        scriptsRead = true
    }

    private fun buildCards(tid: String) {
        speechCards = phCards(scripts.mapValues { it.value.parsed }.toSortedMap(), tid)
    }

    /** Mostra as falas do trainer; [rescan] le a pasta de novo. */
    fun speechLoad(tid: String, rescan: Boolean = false) {
        speechTrainer = tid // marca antes: se falhar, a aba nao fica tentando em loop
        speechError = ""
        speechCards = emptyList()
        if (scriptsRead && !rescan) { buildCards(tid); return }
        run {
            try {
                readScripts()
                buildCards(tid)
                message = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                speechError = "Não consegui ler os scripts: ${e.message ?: e.javaClass.simpleName}."
            } finally {
                speechStatus = ""
            }
        }
    }

    /** Grava uma fala no arquivo dela (inline na chamada, ou no bloco do label). */
    fun speechSave(tid: String, card: PhCard, f: PhField) {
        val value = speechDrafts["$tid|${f.key}"] ?: return
        val path = if (f.mode == PhMode.LABEL) f.labelFile else card.file
        run {
            val script = scripts[path] ?: error("Não achei $path. Toque em Recarregar.")
            script.parsed = withContext(Dispatchers.IO) {
                val old = read(script.id)
                val raw = try { text(old) } catch (e: java.nio.charset.CharacterCodingException) {
                    error("$path tem bytes que não são UTF-8; não vou regravar para não corromper.")
                }
                val lf = raw.replace("\r\n", "\n")
                val new = if (f.mode == PhMode.LABEL) phReplaceLabel(lf, f.label, f.text, value)
                else phReplaceInline(lf, card.start, tid, f.intro, f.text, value)
                backupOnce(script.dirId, script.name, old)
                val bytes = eolLike(old, new).toByteArray()
                try {
                    write(script.id, bytes)
                    check(read(script.id).contentEquals(bytes)) { "A releitura não conferiu." }
                } catch (e: Exception) {
                    write(script.id, old)
                    throw e
                }
                phParse(new)
            }
            speechDrafts = speechDrafts - "$tid|${f.key}"
            buildCards(speechTrainer)
            message = (if (f.intro) "Frase de batalha" else "Frase de derrota") + " salva em $path."
        }
    }

    fun open(b: Block?) { original = b; draft = b; message = "" }

    fun save() {
        val edited = draft ?: return
        val before = original?.parts.orEmpty()
        val d = edited.copy(parts = edited.parts.mapIndexed { i, p ->
            if (i == 0 || p in before) p else finishMon(p, levelUp.forSpecies(p.head.species).orEmpty())
        })
        run {
            val fresh = withContext(Dispatchers.IO) {
                val dir = find("src/data")!!
                val id = children(dir)[d.file]!!.first
                val old = read(id)
                val new = applyBlock(text(old), d).toByteArray()
                // .bak = estado antes da primeira edicao; .prev = antes desta
                for (suffix in listOf("bak", "prev")) {
                    val name = "${d.file}.$suffix"
                    val existing = children(dir)[name]?.first
                    if (suffix == "bak" && existing != null) continue
                    val target = existing ?: D.getDocumentId(
                        D.createDocument(cr, doc(dir), "application/octet-stream", name)!!
                    )
                    write(target, old)
                }
                try {
                    write(id, new)
                    check(read(id).contentEquals(new)) { "A releitura não conferiu." }
                } catch (e: Exception) {
                    write(id, old)
                    throw e
                }
                parseParty(d.file, text(new))
            }
            blocks = blocks.filter { it.file != d.file } + fresh
            open(fresh[d.pos])
            message = "Salvo."
        }
    }
}
