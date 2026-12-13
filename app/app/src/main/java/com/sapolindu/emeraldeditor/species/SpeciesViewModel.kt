package com.sapolindu.emeraldeditor.species

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract as D
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Estado das duas telas de Pokémon: lista de espécies e editor da espécie aberta. */
class SpeciesViewModel(app: Application) : AndroidViewModel(app) {
    internal val cr = app.contentResolver
    private var tree: Uri? = null

    /** Todas as espécies, na ordem dos arquivos gen_*_families.h (sem os detalhes pesados). */
    var all by mutableStateOf(listOf<Species>()); private set
    var lists by mutableStateOf(mapOf<String, List<String>>()); private set
    var draft by mutableStateOf<Species?>(null)
    var original by mutableStateOf<Species?>(null); private set
    var busy by mutableStateOf(false); private set
    var message by mutableStateOf("")
    var warnings by mutableStateOf(listOf<String>()); private set
    val loaded: Boolean get() = all.isNotEmpty()

    private var lvlConfigNote = ""
    private var gen9Cache: String? = null

    // ---------------------------------------------------------------- SAF

    internal fun doc(id: String) = D.buildDocumentUriUsingTree(tree!!, id)

    /** nome -> (documentId, ehPasta) */
    internal fun children(id: String): Map<String, Pair<String, Boolean>> {
        val out = linkedMapOf<String, Pair<String, Boolean>>()
        val cols = arrayOf(D.Document.COLUMN_DOCUMENT_ID, D.Document.COLUMN_DISPLAY_NAME, D.Document.COLUMN_MIME_TYPE)
        cr.query(D.buildChildDocumentsUriUsingTree(tree!!, id), cols, null, null, null)?.use {
            while (it.moveToNext()) out[it.getString(1)] = it.getString(0) to (it.getString(2) == D.Document.MIME_TYPE_DIR)
        }
        return out
    }

    internal fun find(path: String): String? =
        path.split('/').fold(D.getTreeDocumentId(tree!!) as String?) { id, n -> id?.let { children(it)[n]?.first } }

    /** Como [find], mas guarda a listagem das pastas (graphics/pokemon é enorme). */
    internal fun findCached(path: String): String? =
        path.split('/').fold(D.getTreeDocumentId(tree!!) as String?) { id, n -> id?.let { dirs.getOrPut(it) { children(it) }[n]?.first } }

    internal fun read(id: String) = cr.openInputStream(doc(id))!!.use { it.readBytes() }
    internal fun write(id: String, b: ByteArray) = cr.openOutputStream(doc(id), "wt")!!.use { it.write(b) }

    /** UTF-8 estrito: não regravar um arquivo que seria corrompido. */
    internal fun text(b: ByteArray) = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString()

    internal fun textAt(path: String) = find(path)?.let { String(read(it)) }.orEmpty()

    /** Guarda uma cópia .bak na primeira vez que o arquivo é gravado pelo app. */
    internal fun backupOnce(path: String, old: ByteArray) {
        val dirId = find(path.substringBeforeLast('/')) ?: return
        val bak = path.substringAfterLast('/') + ".bak"
        if (bak in children(dirId)) return
        val id = D.getDocumentId(D.createDocument(cr, doc(dirId), "application/octet-stream", bak)!!)
        write(id, old)
    }

    internal fun launchWork(work: suspend () -> Unit) {
        busy = true
        viewModelScope.launch {
            try { work() } catch (e: Exception) { message = e.message ?: e.javaClass.simpleName }
            busy = false
        }
    }

    // ---------------------------------------------------------------- carregar

    /** Lê as espécies do projeto. Não relê se este projeto já está carregado (use [reload]). */
    fun load(uri: Uri) {
        if (tree == uri && loaded) return
        tree = uri
        loadAll()
    }

    fun reload() { if (tree != null) loadAll() }

    private fun loadAll() = launchWork {
        draft = null
        original = null
        message = ""
        gen9Cache = null
        val result = withContext(Dispatchers.IO) {
            val warn = mutableListOf<String>()
            val speciesH = textAt("include/constants/species.h")
            if (speciesH.isEmpty()) warn += "Não consegui ler include/constants/species.h: índices indisponíveis."
            val idx = parseEnum(speciesH, Regex("^\\s*enum\\b.*\\bSpecies\\b"), "SPECIES_")
            val dexH = textAt("include/constants/pokedex.h")
            if (dexH.isEmpty()) warn += "Não consegui ler include/constants/pokedex.h: ordem da Pokédex indisponível."
            val dexMap = parseEnum(dexH, Regex("^\\s*enum\\s+NationalDexOrder\\b"), "NATIONAL_DEX_")

            val dir = find("src/data/pokemon/species_info") ?: error("Pasta src/data/pokemon/species_info não encontrada.")
            val files = children(dir).filter { !it.value.second && Regex("gen_\\d+_families\\.h").matches(it.key) }
                .toSortedMap(compareBy<String> { it.filter(Char::isDigit).toIntOrNull() ?: 0 })
            if (files.isEmpty()) warn += "Nenhum gen_*_families.h em src/data/pokemon/species_info."
            val list = files.flatMap { (name, n) ->
                parseSpeciesFile("src/data/pokemon/species_info/$name", text(read(n.first)), idx, dexMap)
            }
            val pokemonH = textAt("include/constants/pokemon.h")
            val l = mapOf(
                "types" to typeConstants(pokemonH),
                "abilities" to constList(textAt("include/constants/abilities.h"), "ABILITY_"),
                "items" to constList(textAt("include/constants/items.h"), "ITEM_"),
                "moves" to constList(textAt("include/constants/moves.h"), "MOVE_"),
                "species" to idx.entries.sortedBy { it.value }.map { it.key },
                "evoMethods" to constList(enumBody(pokemonH, "EvolutionMethods"), "EVO_"),
                "evoConds" to constList(enumBody(pokemonH, "EvolutionConditions"), "IF_"),
            )
            // o editor de golpes por nível só grava o gen_9.h (igual ao do PC)
            val cfg = Regex("(?m)^\\s*#\\s*define\\s+P_LVL_UP_LEARNSETS\\s+(\\w+)").find(textAt("include/config/pokemon.h"))
            lvlConfigNote = if (cfg != null && cfg.groupValues[1] != "GEN_LATEST" && cfg.groupValues[1] != "GEN_9")
                "o projeto usa P_LVL_UP_LEARNSETS = ${cfg.groupValues[1]}; o editor só grava o gen_9.h." else ""
            if (list.isEmpty()) warn += "Nenhuma espécie encontrada."
            Triple(list, l, warn)
        }
        all = result.first
        lists = result.second
        warnings = result.third
        icons.clear()
        dirs.clear()
    }

    // ---------------------------------------------------------------- abrir / fechar

    fun open(sp: Species?) {
        if (sp == null) {
            draft = null
            original = null
            message = ""
            return
        }
        launchWork {
            val full = withContext(Dispatchers.IO) { details(sp) }
            original = full
            draft = full
            message = ""
        }
    }

    private fun gen9(): String? {
        gen9Cache?.let { return it }
        val id = find("src/data/pokemon/level_up_learnsets/gen_9.h") ?: return null
        return String(read(id)).also { gen9Cache = it }
    }

    /** Golpes por nível e Pokédex da espécie (lidos só ao abrir o editor). */
    private fun details(sp: Species): Species {
        val specId = find(sp.file) ?: error("Não achei ${sp.file}.")
        val t = text(read(specId))
        val (name, why) = lvlNameOf(t, sp.id)
        var moves: List<LvlMove>? = null
        var note = why
        if (why.isEmpty()) {
            if (lvlConfigNote.isNotEmpty()) note = lvlConfigNote
            else {
                val g = gen9()
                if (g == null) note = "não achei src/data/pokemon/level_up_learnsets/gen_9.h."
                else loadLvl(g, name).let { moves = it.first; note = it.second }
            }
        }
        return sp.copy(lvlName = name, lvl = moves, lvlNote = note, dex = loadDex(t, sp.id))
    }

    // ---------------------------------------------------------------- validar / salvar

    private fun validate(d: Species): String? {
        val L = lists
        fun bad(key: String, label: String, options: List<String>): String? {
            if (key !in d.ed) return null
            val v = d.f[key].orEmpty()
            return if (options.isNotEmpty() && v !in options) "$label: \"$v\" não existe no projeto." else null
        }
        listOf(
            bad("type1", "Tipo 1", L["types"].orEmpty()), bad("type2", "Tipo 2", L["types"].orEmpty()),
            bad("ability1", "Habilidade 1", L["abilities"].orEmpty()), bad("ability2", "Habilidade 2", L["abilities"].orEmpty()),
            bad("hiddenAbility", "Habilidade oculta", L["abilities"].orEmpty()),
            bad("itemCommon", "Item comum", L["items"].orEmpty()), bad("itemRare", "Item raro", L["items"].orEmpty()),
            bad("eggGroup1", "Grupo de ovo 1", EGG_GROUPS), bad("eggGroup2", "Grupo de ovo 2", EGG_GROUPS),
            bad("growthRate", "Crescimento", GROWTH_RATES),
        ).firstNotNullOfOrNull { it }?.let { return it }
        for (k in STAT_KEYS + listOf("catchRate", "expYield", "eggCycles") + EV_KEYS) {
            if (k in d.ed && d.f[k].orEmpty().toIntOrNull() == null) return "$k: digite um número."
        }
        if ("friendship" in d.ed && !Regex("^\\w+$").matches(d.f["friendship"].orEmpty())) return "friendship: digite um número ou uma constante."
        if ("genderRatio" in d.ed && !Regex("^(?:MON_MALE|MON_FEMALE|MON_GENDERLESS|PERCENT_FEMALE\\(\\s*[0-9]+(?:\\.[0-9]+)?\\s*\\))$").matches(d.f["genderRatio"].orEmpty()))
            return "Gênero: valor inválido."
        if ("evos" in d.ed) {
            for ((i, e) in d.evos.withIndex()) {
                val n = i + 1
                if (L["evoMethods"].orEmpty().let { it.isNotEmpty() && e.method !in it }) return "Evolução $n: método \"${e.method}\" não existe."
                if (L["species"].orEmpty().let { it.isNotEmpty() && e.species !in it }) return "Evolução $n: espécie \"${e.species}\" não existe."
                for (c in e.conds) {
                    if (L["evoConds"].orEmpty().let { it.isNotEmpty() && c.type !in it }) return "Evolução $n: condição \"${c.type}\" não existe."
                }
            }
        }
        d.lvl?.forEach { m ->
            if (m.move.isEmpty() || L["moves"].orEmpty().let { it.isNotEmpty() && m.move !in it }) return "Golpes por nível: escolha um golpe válido (\"${m.move}\")."
        }
        return null
    }

    fun save() {
        val d = draft ?: return
        val o = original ?: return
        if (busy || d == o) return
        validate(d)?.let { message = it; return }
        launchWork {
            message = withContext(Dispatchers.IO) {
                // 1) monta TODOS os textos novos; se algo não bater, nada é gravado
                val specId = find(d.file) ?: error("Não achei ${d.file}.")
                val oldSpec = read(specId)
                val oldText = text(oldSpec)
                var newText = oldText
                if (d.f != o.f || d.evos != o.evos) newText = applySpecies(newText, o, d)
                val od = o.dex
                val nd = d.dex
                if (od != null && nd != null && od != nd) newText = applyDex(newText, d.id, od, nd)

                val gen9Path = "src/data/pokemon/level_up_learnsets/gen_9.h"
                var lvlPlan: Triple<String, ByteArray, String>? = null // id, bytes antigos, texto novo
                if (d.lvl != o.lvl && d.lvl != null && o.lvl != null) {
                    val gid = find(gen9Path) ?: error("Não achei $gen9Path.")
                    val oldG = read(gid)
                    lvlPlan = Triple(gid, oldG, applyLvl(text(oldG), d.lvlName, o.lvl, d.lvl))
                }
                // 2) grava (com .bak da primeira vez)
                var wrote = 0
                if (newText != oldText) {
                    backupOnce(d.file, oldSpec)
                    write(specId, newText.toByteArray())
                    wrote++
                }
                lvlPlan?.let { (gid, oldG, t) ->
                    try {
                        backupOnce(gen9Path, oldG)
                        write(gid, t.toByteArray())
                        wrote++
                    } catch (e: Exception) {
                        if (newText != oldText) write(specId, oldSpec) // desfaz a primeira metade
                        throw e
                    }
                    gen9Cache = null
                }
                if (wrote == 0) "Nada mudou no .h." else "Salvo. Rode o make no projeto."
            }
            original = d
            all = all.map { if (it.id == d.id) d.copy(lvl = null, lvlNote = "", lvlName = "", dex = null) else it }
        }
    }

    // ---------------------------------------------------------------- ícones

    private val dirs = ConcurrentHashMap<String, Map<String, Pair<String, Boolean>>>()
    private val icons = ConcurrentHashMap<String, ImageBitmap>()
    private val gate = Semaphore(3)

    /** SPECIES_VULPIX_ALOLA -> graphics/pokemon/vulpix/alola/icon.png (ou o ícone da forma base). */
    suspend fun icon(species: String): ImageBitmap? {
        icons[species]?.let { return it }
        if (tree == null) return null
        return gate.withPermit {
            withContext(Dispatchers.IO) {
                runCatching {
                    fun list(id: String) = dirs.getOrPut(id) { children(id) }
                    val words = species.removePrefix("SPECIES_").lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
                    var dir = find("graphics/pokemon")!!
                    var best: String? = null
                    var i = 0
                    while (i < words.size) {
                        val end = (words.size downTo i + 1).firstOrNull {
                            list(dir)[words.subList(i, it).joinToString("_")]?.second == true
                        } ?: break
                        dir = list(dir).getValue(words.subList(i, end).joinToString("_")).first
                        list(dir)["icon.png"]?.let { best = it.first }
                        i = end
                    }
                    best?.let { decode(it) }?.also { icons[species] = it }
                }.getOrNull()
            }
        }
    }

    // ícone = tira vertical de quadros: mostra o 1º. A cor do canto vira transparente.
    private fun decode(id: String): ImageBitmap? = runCatching {
        val bytes = read(id)
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val w = src.width
        val h = minOf(src.height, w)
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val bg = px[0]
        for (i in px.indices) if (px[i] == bg) px[i] = 0
        Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
    }.getOrNull()
}
