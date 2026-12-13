package com.sapolindu.emeraldeditor.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sapolindu.emeraldeditor.species.*
import kotlinx.coroutines.*
import java.io.*
import java.util.zip.*

internal class Png(val w: Int, val h: Int, val px: IntArray, val pal: IntArray)

internal fun decodePng(b: ByteArray): Png {
    val d = DataInputStream(b.inputStream()); d.readLong()
    var w = 0; var h = 0; var depth = 0; var pal = IntArray(0)
    val z = ByteArrayOutputStream()
    while (true) {
        val n = d.readInt()
        val t = String(ByteArray(4).also { d.readFully(it) })
        val c = ByteArray(n).also { d.readFully(it) }; d.readInt()
        if (t == "IHDR") {
            val i = DataInputStream(c.inputStream()); w = i.readInt(); h = i.readInt(); depth = c[8].toInt()
            require(c[9].toInt() == 3 && c[12].toInt() == 0) { "O PNG precisa ser indexado e sem entrelaçamento." }
        }
        if (t == "PLTE") pal = IntArray(n / 3) { (0xFF shl 24) or ((c[it * 3].toInt() and 255) shl 16) or ((c[it * 3 + 1].toInt() and 255) shl 8) or (c[it * 3 + 2].toInt() and 255) }
        if (t == "IDAT") z.write(c)
        if (t == "IEND") break
    }
    val raw = DataInputStream(InflaterInputStream(z.toByteArray().inputStream()))
    val stride = (w * depth + 7) / 8
    var prev = IntArray(stride)
    val px = IntArray(w * h)
    for (y in 0 until h) {
        val f = raw.readUnsignedByte()
        val row = IntArray(stride)
        for (x in 0 until stride) {
            val a = if (x > 0) row[x - 1] else 0
            val up = prev[x]
            val c = if (x > 0) prev[x - 1] else 0
            val p = a + up - c
            val paeth = if (Math.abs(p - a) <= Math.abs(p - up) && Math.abs(p - a) <= Math.abs(p - c)) a else if (Math.abs(p - up) <= Math.abs(p - c)) up else c
            row[x] = (raw.readUnsignedByte() + when (f) { 1 -> a; 2 -> up; 3 -> (a + up) / 2; 4 -> paeth; else -> 0 }) and 255
        }
        for (x in 0 until w) px[y * w + x] = (row[x * depth / 8] shr (8 - depth - x * depth % 8)) and ((1 shl depth) - 1)
        prev = row
    }
    return Png(w, h, px, pal)
}

/** Troca as cores do PLTE pelas da paleta escolhida (para exportar normal ou shiny). */
private fun recolor(b: ByteArray, pal: IntArray): ByteArray {
    val out = b.copyOf()
    var p = 8
    while (p + 8 < out.size) {
        val n = java.nio.ByteBuffer.wrap(out, p, 4).int
        if (String(out, p + 4, 4) == "PLTE") {
            for (i in 0 until minOf(n / 3, pal.size)) for (k in 0..2) out[p + 8 + i * 3 + k] = (pal[i] shr (16 - 8 * k)).toByte()
            val crc = CRC32().apply { update(out, p + 4, n + 4) }.value.toInt()
            java.nio.ByteBuffer.wrap(out, p + 8 + n, 4).putInt(crc)
        }
        p += n + 12
    }
    return out
}

private fun jasc(s: String): IntArray = s.lines().drop(3).mapNotNull { l ->
    val v = l.trim().split(" ").mapNotNull { it.toIntOrNull() }
    if (v.size == 3) (0xFF shl 24) or (v[0] shl 16) or (v[1] shl 8) or v[2] else null
}.toIntArray()

private fun bitmap(w: Int, h: Int, px: IntArray) = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()

/** Valor numérico de um campo; em ternário de config usa o ramo ativo. */
private val TERN = Regex("""(P_\w+)\s*\?\s*(\d+)\s*:\s*(\d+)""")

@Composable
fun SpritesTab(vm: SpeciesViewModel, d: Species, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val cr = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf(mapOf<String, ByteArray>()) }
    var paths by remember { mutableStateOf(mapOf<String, String>()) }
    var block by remember { mutableStateOf(listOf<String>()) }
    var cfg by remember { mutableStateOf("") }
    var dexList by remember { mutableStateOf(listOf<String>()) }
    var envs by remember { mutableStateOf(listOf<String>()) }
    var env by remember { mutableStateOf("tall_grass") }
    var shiny by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var version by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var editingOw by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf("") }
    val canEdit = d.locked.isEmpty()

    fun on(name: String) = Regex("(?m)^\\s*#\\s*define\\s+$name\\s+(TRUE|1)\\b").containsMatchIn(cfg)
    fun raw(key: String) = block.firstNotNullOfOrNull { Regex("^\\s*\\.$key\\s*=\\s*(.*?)\\s*,").find(it)?.groupValues?.get(1) }
    fun num(key: String): Int? = raw(key)?.let { v -> v.toIntOrNull() ?: TERN.matchEntire(v)?.let { it.groupValues[if (on(it.groupValues[1])) 2 else 3].toInt() } }

    fun io(work: () -> Unit) = scope.launch {
        try { withContext(Dispatchers.IO) { work() } } catch (e: Exception) { msg = e.message ?: "Erro" }
        version++
    }

    LaunchedEffect(version) {
        withContext(Dispatchers.IO) {
            runCatching {
                cfg = vm.textAt("include/config/pokemon.h")
                val lines = vm.textAt(d.file).split("\n")
                val b = findBlock(lines, d.id) ?: error("Bloco da espécie não encontrado.")
                block = lines.subList(b.s, b.e + 1)
                val gfx = vm.textAt("src/data/graphics/pokemon.h")
                // pasta da espécie, da mais específica (forma) para a base
                val words = d.id.removePrefix("SPECIES_").lowercase().split('_')
                val folders = mutableListOf<String>()
                var dir = "graphics/pokemon"
                var i = 0
                while (i < words.size) {
                    val end = (words.size downTo i + 1).firstOrNull { vm.findCached("$dir/" + words.subList(i, it).joinToString("_")) != null } ?: break
                    dir += "/" + words.subList(i, end).joinToString("_")
                    folders.add(0, dir)
                    i = end
                }
                val front = raw("frontPic")
                val suffix = front?.substringAfter('_')
                val wanted = listOf(
                    Triple("front", front, listOf("anim_front.png", "front.png")),
                    Triple("back", raw("backPic"), listOf("back.png")),
                    Triple("normal", raw("palette") ?: suffix?.let { "gMonPalette_$it" }, listOf("normal.pal")),
                    Triple("shiny", raw("shinyPalette") ?: suffix?.let { "gMonShinyPalette_$it" }, listOf("shiny.pal")),
                    Triple("icon", raw("iconSprite"), listOf("icon.png")),
                    Triple("ow", null, listOf("overworld.png")),
                    Triple("owNormal", null, listOf("overworld_normal.pal")),
                    Triple("owShiny", null, listOf("overworld_shiny.pal")),
                    Triple("foot", null, listOf("footprint.png")),
                )
                val p = linkedMapOf<String, String>()
                for ((k, sym, names) in wanted) {
                    val ext = names[0].substringAfterLast('.')
                    val all = if (sym == null) emptyList() else
                        Regex("\\b$sym\\[\\]\\s*=\\s*INC\\w+\\(\\s*\"([^\"]+)\"").findAll(gfx).map { it.groupValues[1] }.toList()
                    val gba = on(if (k == "icon") "P_GBA_STYLE_SPECIES_ICONS" else "P_GBA_STYLE_SPECIES_GFX")
                    // INCBIN antigo aponta para .4bpp/.gbapal: o arquivo editável é o .png/.pal
                    val fromSym = (all.firstOrNull { it.contains("_gba") == gba } ?: all.firstOrNull())
                        ?.let { it.substringBeforeLast('/') + "/" + it.substringAfterLast('/').substringBefore('.') + "." + ext }
                    val candidates = listOfNotNull(fromSym) + folders.flatMap { f -> names.map { "$f/$it" } }
                    candidates.firstOrNull { vm.findCached(it) != null }?.let { p[k] = it }
                }
                raw("iconPalIndex")?.let { p["iconPal"] = "graphics/pokemon/icon_palettes/pal${num("iconPalIndex")}.pal" }
                paths = p
                files = p.mapNotNull { (k, v) -> runCatching { k to vm.read(vm.findCached(v)!!) }.getOrNull() }.toMap()
                dexList = Regex("(?m)^\\s*(NATIONAL_DEX_\\w+)").findAll(vm.textAt("include/constants/pokedex.h")).map { it.groupValues[1] }.distinct().toList()
                envs = vm.find("graphics/battle_environment")?.let { id -> vm.children(id).filter { it.value.second }.keys.sorted() }.orEmpty()
            }.onFailure { msg = it.message ?: "Erro" }
        }
        loading = false
    }

    fun save(path: String, bytes: ByteArray) {
        val id = vm.findCached(path) ?: error("$path não existe.")
        vm.backupOnce(path, vm.read(id))
        vm.write(id, bytes)
        msg = "Gravado: $path"
    }

    fun setLine(key: String, value: String) = io {
        val lines = vm.textAt(d.file).split("\n").toMutableList()
        val b = findBlock(lines, d.id) ?: error("Bloco não encontrado.")
        val re = Regex("^(\\s*\\.$key\\s*=\\s*)(.*?)(\\s*,.*)$")
        val i = (b.s..b.e).singleOrNull { re.containsMatchIn(lines[it].trimEnd('\r')) } ?: error(".$key não está no bloco.")
        val m = re.find(lines[i].trimEnd('\r'))!!
        val t = TERN.matchEntire(m.groupValues[2])
        val v = if (t == null) value else {
            val yes = on(t.groupValues[1])
            "${t.groupValues[1]} ? ${if (yes) value else t.groupValues[2]} : ${if (yes) t.groupValues[3] else value}"
        }
        lines[i] = m.groupValues[1] + v + m.groupValues[3] + if (lines[i].endsWith('\r')) "\r" else ""
        save(d.file, lines.joinToString("\n").toByteArray())
    }

    val importer = rememberLauncherForActivityResult(OpenDocument()) { uri: Uri? ->
        if (uri != null) io {
            val new = cr.openInputStream(uri)!!.use { it.readBytes() }
            val path = paths.getValue(target)
            if (path.endsWith(".pal")) {
                require(String(new).startsWith("JASC-PAL") && jasc(String(new)).size == 16) { "Use um .pal JASC com 16 cores." }
            } else {
                val img = decodePng(new)
                val old = decodePng(files.getValue(target))
                require(img.w == old.w && img.h == old.h) { "Tamanho precisa ser ${old.w}×${old.h}." }
                require(img.px.all { it <= if (target == "foot") 1 else 15 }) { "Cores demais para este sprite." }
            }
            save(path, new)
        }
    }
    val exporter = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri: Uri? ->
        if (uri != null) io {
            var bytes = files.getValue(target)
            val palKey = when (target) {
                "front", "back" -> if (shiny) "shiny" else "normal"
                "ow" -> if (shiny) "owShiny" else "owNormal"
                "icon" -> "iconPal"
                else -> ""
            }
            files[palKey]?.let { bytes = recolor(bytes, jasc(String(it))) }
            cr.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
            msg = "Exportado."
        }
    }

    @Composable
    fun Actions(key: String, label: String) {
        Text("$label: ${paths[key] ?: "não encontrado"}", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ target = key; importer.launch(arrayOf("*/*")) }, enabled = canEdit && key in files) { Text("Importar") }
            OutlinedButton({ target = key; exporter.launch(paths.getValue(key).substringAfterLast('/')) }, enabled = key in files) { Text("Exportar") }
        }
    }

    @Composable
    fun Sprite(key: String, label: String, palKey: String) {
        val result = remember(files[key], files[palKey]) {
            runCatching {
                val p = decodePng(files.getValue(key))
                val pal = files[palKey]?.let { jasc(String(it)) } ?: p.pal
                bitmap(p.w, p.h, IntArray(p.px.size) { i -> if (p.px[i] == 0 && key != "foot") 0 else pal.getOrElse(p.px[i]) { 0 } })
            }
        }
        val img = result.getOrNull()
        if (key in files) result.exceptionOrNull()?.let { Text("$label: ${it.message}", color = MaterialTheme.colorScheme.error) }
        img?.let { Image(it, label, Modifier.width((it.width * if (it.width <= 16) 6 else if (it.width <= 64) 2 else 1).dp).aspectRatio(it.width.toFloat() / it.height), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.None) }
        Actions(key, label)
    }

    val ow = files["ow"]
    if (editingOw && ow != null) {
        OwEditor(
            ow, files["owNormal"]?.let { jasc(String(it)) }, files["owShiny"]?.let { jasc(String(it)) }, msg,
            onSave = { bytes -> io { save(paths.getValue("ow"), bytes) } },
            onClose = { editingOw = false },
        )
        return
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onBack) { Text("← ${d.name}") }
        Text("Importar e posição gravam na hora (cópia .bak na primeira vez).", style = MaterialTheme.typography.bodySmall)
        if (msg.isNotEmpty()) Text(msg, color = MaterialTheme.colorScheme.primary)
        if (loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("Procurando sprites… (a primeira vez demora)")
        }
        FilterChip(shiny, { shiny = !shiny }, { Text("Shiny") })

        val pal = if (shiny) "shiny" else "normal"
        Text("Batalha (paleta compartilhada)", style = MaterialTheme.typography.titleMedium)
        Sprite("front", "Frente", pal)
        Sprite("back", "Costas", pal)
        Actions(pal, "Paleta")

        Text("Overworld", style = MaterialTheme.typography.titleMedium)
        val owPal = if (shiny) "owShiny" else "owNormal"
        Sprite("ow", "Follower", owPal)
        Button({ msg = ""; editingOw = true }, enabled = canEdit && "ow" in files) { Text("Editar OW") }
        Actions(owPal, "Paleta")

        Text("Ícone (paletas usadas por várias espécies)", style = MaterialTheme.typography.titleMedium)
        Sprite("icon", "Ícone", "iconPal")
        if (canEdit) Row { for (i in 0..5) FilterChip(num("iconPalIndex") == i, { setLine("iconPalIndex", "$i") }, { Text("$i") }) }

        Text("Pegada", style = MaterialTheme.typography.titleMedium)
        Sprite("foot", "Pegada", "")

        Text("Índice da Dex Nacional", style = MaterialTheme.typography.titleMedium)
        raw("natDexNum")?.let { cur -> 
            var dex by remember(cur) { mutableStateOf(cur) }
            if (canEdit) {
                ConstPicker("natDexNum", dex, dexList) { dex = it }
                Button({ setLine("natDexNum", dex) }, enabled = dex != cur && dex in dexList) { Text("Gravar índice") }
            } else Text(cur)
        }

        Text("Posição na batalha", style = MaterialTheme.typography.titleMedium)
        val y = num("backPicYOffset")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ setLine("backPicYOffset", "${y!! - 1}") }, enabled = canEdit && y != null && y > 0) { Text("▲") }
            OutlinedButton({ setLine("backPicYOffset", "${y!! + 1}") }, enabled = canEdit && y != null) { Text("▼") }
            Text("Y = ${y ?: "vem de macro"}")
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) { for (e in envs) FilterChip(env == e, { env = e }, { Text(e) }) }
        var bg by remember { mutableStateOf<IntArray?>(null) }
        LaunchedEffect(env) {
            bg = withContext(Dispatchers.IO) {
                runCatching {
                    fun get(n: String) = vm.read(vm.find("graphics/battle_environment/$env/$n")!!)
                    val t = decodePng(get("tiles.png")); val c = jasc(String(get("palette.pal"))); val map = get("map.bin")
                    fun entry(i: Int) = (map[i * 2].toInt() and 255) or ((map[i * 2 + 1].toInt() and 255) shl 8)
                    val cells = (0 until 14 * 32).filter { it % 32 < 30 && it * 2 + 1 < map.size }
                    val min = cells.minOf { entry(it) shr 12 }
                    val out = IntArray(240 * 160) { c[0] }
                    for (i in cells) {
                        val v = entry(i); val n = v and 1023
                        if (n >= t.w / 8 * (t.h / 8)) continue
                        for (yy in 0..7) for (xx in 0..7) {
                            val sx = n % (t.w / 8) * 8 + if (v and 1024 != 0) 7 - xx else xx
                            val sy = n / (t.w / 8) * 8 + if (v and 2048 != 0) 7 - yy else yy
                            val q = t.px[sy * t.w + sx] and 15
                            if (q != 0) out[(i / 32 * 8 + yy) * 240 + i % 32 * 8 + xx] = c.getOrElse(((v shr 12) - min) * 16 + q) { c[0] }
                        }
                    }
                    out
                }.getOrNull()
            }
        }
        val scene = remember(bg, files["back"], files[pal], y) {
            runCatching {
                val out = bg?.copyOf() ?: IntArray(240 * 160) { 0xFF78B078.toInt() }
                val s = decodePng(files.getValue("back")); val c = jasc(String(files.getValue(pal)))
                for (yy in 0 until minOf(64, s.h)) for (xx in 0 until minOf(64, s.w)) {
                    val q = s.px[yy * s.w + xx]; val sy = 48 + (y ?: 0) + yy
                    if (q != 0 && sy in 0..111) out[sy * 240 + 40 + xx] = c[q]
                }
                out.fill(0xFF283848.toInt(), 112 * 240, out.size)
                bitmap(240, 160, out)
            }.getOrNull()
        }
        scene?.let { Image(it, "Prévia da batalha", Modifier.fillMaxWidth().aspectRatio(1.5f), filterQuality = FilterQuality.None) }
    }
}
