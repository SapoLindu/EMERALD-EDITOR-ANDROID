package com.sapolindu.emeraldeditor.map

import com.sapolindu.emeraldeditor.ow.OwTexts
import com.sapolindu.emeraldeditor.ow.decodeIndexedPng
import com.sapolindu.emeraldeditor.ow.incOf
import com.sapolindu.emeraldeditor.ow.parseInfoBlocks
import com.sapolindu.emeraldeditor.ow.parsePointers
import com.sapolindu.emeraldeditor.ow.picVarOf
import com.sapolindu.emeraldeditor.ow.sourcePath

/*
 * Eventos de objeto (object_events do map.json), na lógica do Porymap.
 * Sem dependência do Android: roda e é testada em qualquer JVM.
 */

/**
 * Um item de "object_events". [raw] = entrada que o editor ainda não edita (ex.: clone_object):
 * é gravada exatamente como veio. [extra] = campos que o editor não conhece (atributos custom, "type").
 */
data class ObjEvent(
    val localId: String = "",
    val gfx: String = "",
    val x: Int = 0,
    val y: Int = 0,
    val elevation: Int = 0,
    val movement: String = "",
    val rx: Int = 0,
    val ry: Int = 0,
    val trainerType: String = "",
    val sight: String = "0",
    val script: String = "NULL",
    val flag: String = "0",
    val extra: Map<String, Any?> = emptyMap(),
    val raw: Map<String, Any?>? = null,
) {
    val editable: Boolean get() = raw == null

    /** Clone Object (type "clone"): guardado em [raw], mas editável pelos campos do Porymap. */
    val isClone: Boolean get() = raw?.get("type") == "clone"

    /** Pode ser movido no mapa. */
    val movable: Boolean get() = editable || isClone
}

/** Sprite já recortado: [argb] com w*h pixels (0 = transparente). */
class SpriteImg(val w: Int, val h: Int, val argb: IntArray)

object MapEvents {
    private val KNOWN = setOf(
        "local_id", "graphics_id", "x", "y", "elevation", "movement_type", "movement_range_x",
        "movement_range_y", "trainer_type", "trainer_sight_or_berry_tree_id", "script", "flag",
    )

    private fun str(v: Any?): String = when (v) {
        null -> ""
        is String -> v
        is Double -> if (v == Math.floor(v) && !v.isInfinite()) v.toLong().toString() else v.toString()
        else -> v.toString()
    }

    private fun int(v: Any?): Int = when (v) {
        is Double -> v.toInt()
        is Int -> v
        is String -> v.trim().toIntOrNull() ?: 0
        else -> 0
    }

    /** Lê "object_events" de um map.json já interpretado. */
    fun parseObjects(json: Map<String, Any?>): List<ObjEvent> =
        json["object_events"].asList()?.mapNotNull { e ->
            val o = e.asObj() ?: return@mapNotNull null
            val type = o["type"] as? String
            if (type != null && type != "object") {
                return@mapNotNull if (type == "clone") {
                    ObjEvent(localId = str(o["local_id"]), gfx = str(o["graphics_id"]), x = int(o["x"]), y = int(o["y"]), raw = o)
                } else {
                    ObjEvent(x = int(o["x"]), y = int(o["y"]), raw = o)
                }
            }
            ObjEvent(
                localId = str(o["local_id"]), gfx = str(o["graphics_id"]),
                x = int(o["x"]), y = int(o["y"]), elevation = int(o["elevation"]),
                movement = str(o["movement_type"]), rx = int(o["movement_range_x"]), ry = int(o["movement_range_y"]),
                trainerType = str(o["trainer_type"]), sight = str(o["trainer_sight_or_berry_tree_id"]),
                script = str(o["script"]), flag = str(o["flag"]),
                extra = o.filterKeys { it !in KNOWN },
            )
        } ?: emptyList()

    // ------------------------------------------------------------------ Clone Object

    private val CLONE_KNOWN = setOf("local_id", "type", "graphics_id", "x", "y", "target_local_id", "target_map")

    /** Monta um Clone Object na ordem de campos do Porymap (CloneObjectEvent::buildEventJson). */
    fun cloneOf(r: Map<String, Any?>): ObjEvent {
        val m = LinkedHashMap<String, Any?>()
        val lid = str(r["local_id"])
        if (lid.isNotEmpty()) m["local_id"] = lid
        m["type"] = "clone"
        m["graphics_id"] = str(r["graphics_id"])
        m["x"] = int(r["x"])
        m["y"] = int(r["y"])
        m["target_local_id"] = r["target_local_id"] ?: "1"
        m["target_map"] = str(r["target_map"])
        for ((k, v) in r) if (k !in CLONE_KNOWN) m[k] = v
        return ObjEvent(localId = lid, gfx = str(m["graphics_id"]), x = int(m["x"]), y = int(m["y"]), raw = m)
    }

    /** Clone novo (padrões do Porymap: alvo = objeto 1 do próprio mapa). */
    fun newClone(gfx: String, x: Int, y: Int, targetMap: String): ObjEvent =
        cloneOf(linkedMapOf("type" to "clone", "graphics_id" to gfx, "x" to x, "y" to y, "target_local_id" to "1", "target_map" to targetMap))

    /** Troca um campo do clone (value já no tipo certo). */
    fun cloneSet(e: ObjEvent, key: String, value: Any?): ObjEvent = cloneOf((e.raw ?: emptyMap()) + (key to value))

    /** Troca um campo a partir de texto; target_local_id continua número se já era número no arquivo. */
    fun cloneText(e: ObjEvent, key: String, text: String): ObjEvent {
        val old = e.raw?.get(key)
        val v: Any = if (key == "target_local_id" && (old is Double || old is Int) && text.trim().toIntOrNull() != null) text.trim().toInt() else text
        return cloneSet(e, key, v)
    }

    // ------------------------------------------------------------------ gravação

    internal fun quote(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) when {
            c == '"' -> sb.append("\\\"")
            c == '\\' -> sb.append("\\\\")
            c == '\n' -> sb.append("\\n")
            c == '\r' -> sb.append("\\r")
            c == '\t' -> sb.append("\\t")
            c < ' ' -> sb.append("\\u%04x".format(c.code))
            else -> sb.append(c)
        }
        return sb.append('"').toString()
    }

    internal fun write(v: Any?, ind: String, nl: String, sb: StringBuilder) {
        when (v) {
            null -> sb.append("null")
            is String -> sb.append(quote(v))
            is Boolean -> sb.append(v.toString())
            is Int -> sb.append(v)
            is Double -> sb.append(if (v == Math.floor(v) && !v.isInfinite()) v.toLong().toString() else v.toString())
            is Map<*, *> -> {
                if (v.isEmpty()) { sb.append("{}"); return }
                sb.append('{')
                var first = true
                for ((k, x) in v) {
                    if (!first) sb.append(',')
                    first = false
                    sb.append(nl).append(ind).append("  ").append(quote(k.toString())).append(": ")
                    write(x, "$ind  ", nl, sb)
                }
                sb.append(nl).append(ind).append('}')
            }
            is List<*> -> {
                if (v.isEmpty()) { sb.append("[]"); return }
                sb.append('[')
                var first = true
                for (x in v) {
                    if (!first) sb.append(',')
                    first = false
                    sb.append(nl).append(ind).append("  ")
                    write(x, "$ind  ", nl, sb)
                }
                sb.append(nl).append(ind).append(']')
            }
            else -> sb.append(quote(v.toString()))
        }
    }

    /** Ordem de campos do Porymap (ObjectEvent::buildEventJson). */
    private fun fields(e: ObjEvent): Map<String, Any?> {
        e.raw?.let { return it }
        val m = LinkedHashMap<String, Any?>()
        if (e.localId.isNotEmpty()) m["local_id"] = e.localId
        if ("type" in e.extra) m["type"] = e.extra["type"]
        m["graphics_id"] = e.gfx
        m["x"] = e.x
        m["y"] = e.y
        m["elevation"] = e.elevation
        m["movement_type"] = e.movement
        m["movement_range_x"] = e.rx
        m["movement_range_y"] = e.ry
        m["trainer_type"] = e.trainerType
        m["trainer_sight_or_berry_tree_id"] = e.sight
        m["script"] = e.script
        m["flag"] = e.flag
        for ((k, v) in e.extra) if (k != "type") m[k] = v
        return m
    }

    /** Posição do "[" e do "]" que fecha o array "object_events" (ou null). */
    private fun arraySpan(text: String): Pair<Int, Int>? {
        val key = Regex("\"object_events\"\\s*:\\s*\\[").find(text) ?: return null
        val open = key.range.last
        var depth = 0
        var i = open
        var inStr = false
        while (i < text.length) {
            val c = text[i]
            if (inStr) {
                if (c == '\\') i++ else if (c == '"') inStr = false
            } else when (c) {
                '"' -> inStr = true
                '[' -> depth++
                ']' -> { depth--; if (depth == 0) return open to i }
            }
            i++
        }
        return null
    }

    /** Troca só o array "object_events" do map.json; o resto do arquivo fica como estava. */
    fun writeObjects(text: String, objs: List<ObjEvent>): String {
        val (open, close) = arraySpan(text) ?: throw MapLoadException("Não achei \"object_events\" no map.json.")
        val crlf = text.contains("\r\n")
        val nl = if (crlf) "\r\n" else "\n"
        val lineStart = text.lastIndexOf('\n', open) + 1
        val ind = text.substring(lineStart).takeWhile { it == ' ' || it == '\t' }
        val sb = StringBuilder("[")
        objs.forEachIndexed { n, o ->
            if (n > 0) sb.append(',')
            sb.append(nl).append(ind).append("  ")
            write(fields(o), "$ind  ", nl, sb)
        }
        if (objs.isNotEmpty()) sb.append(nl).append(ind)
        sb.append(']')
        return text.substring(0, open) + sb + text.substring(close + 1)
    }
}

/**
 * Tudo que o Porymap lê do projeto para montar o painel de eventos e desenhar sprites:
 * lista de sprites, movimentos, tipos de treinador, flags, espécies e o limite de objetos.
 */
class EventCatalog private constructor(
    private val files: ProjectFiles,
    val gfxIds: List<String>,
    val movements: List<String>,
    val trainerTypes: List<String>,
    val species: List<String>,
    val flags: List<String>,
    val maxObjects: Int,
    val defaultGfx: String,
    private val info: Map<String, Map<String, String>>,
    private val structOf: Map<String, String>,
    private val facing: Map<String, String>,
    private val texts: OwTexts,
) {
    private val cache = HashMap<String, SpriteImg?>()

    /** Frame do sprite conforme o movimento (o Porymap usa o sentido em que o NPC nasce olhando). */
    private fun frameFor(movement: String): Pair<Int, Boolean> = when (facing[movement] ?: "DIR_SOUTH") {
        "DIR_NORTH" -> 1 to false
        "DIR_WEST" -> 2 to false
        "DIR_EAST" -> 2 to true
        else -> 0 to false
    }

    @Synchronized
    fun sprite(gfx: String, movement: String): SpriteImg? {
        val (frame, flip) = frameFor(movement)
        val key = "$gfx#$frame#$flip"
        if (cache.containsKey(key)) return cache[key]
        val img = try { load(gfx, frame, flip) } catch (e: Exception) { null }
        cache[key] = img
        return img
    }

    private fun crop(sheet: com.sapolindu.emeraldeditor.ow.OwIndexed, sw: Int, sh: Int, frame: Int, flip: Boolean, follower: Boolean): SpriteImg {
        val w = if (sw <= 0) sheet.w else sw
        val h = if (sh <= 0) sheet.h else sh
        val x0: Int
        val y0: Int
        if (follower) {
            val cols = maxOf(1, sheet.w / h)
            x0 = ((frame * 2) % cols) * h
            y0 = 0
        } else {
            val x = frame * w
            val y = ((frame * w) / sheet.w) * h
            x0 = x % sheet.w
            y0 = y % sheet.h
        }
        val out = IntArray(w * h)
        for (yy in 0 until h) for (xx in 0 until w) {
            val sx = x0 + (if (flip) w - 1 - xx else xx)
            val sy = y0 + yy
            if (sx >= sheet.w || sy >= sheet.h) continue
            val idx = sheet.idx[sy * sheet.w + sx]
            if (idx == 0) continue
            out[yy * w + xx] = 0xFF000000.toInt() or (sheet.pal.getOrElse(idx) { 0 } and 0xFFFFFF)
        }
        return SpriteImg(w, h, out)
    }

    private fun load(gfx: String, frame: Int, flip: Boolean): SpriteImg? {
        val sp = Regex("""^OBJ_EVENT_GFX_SPECIES\((\w+)\)$""").find(gfx)
        if (sp != null) {
            val bytes = files.readBytes("graphics/pokemon/${sp.groupValues[1].lowercase()}/overworld.png") ?: return null
            val sheet = decodeIndexedPng(bytes) ?: return null
            return crop(sheet, sheet.h, sheet.h, frame, flip, follower = true)
        }
        val struct = structOf[gfx] ?: return null
        val f = info[struct] ?: return null
        val images = f["images"].orEmpty()
        val png = texts.picVarOf(images)?.let { texts.incOf(it) }?.let { sourcePath(it) } ?: return null
        val sheet = decodeIndexedPng(files.readBytes(png) ?: return null) ?: return null
        var sw = -1
        var sh = -1
        Regex("""\S+_(\d+)x(\d+)""").find(f["subspriteTables"].orEmpty())?.let {
            sw = it.groupValues[1].toInt(); sh = it.groupValues[2].toInt()
        }
        if (sw <= 0 || sh <= 0) {
            sw = f["width"]?.toIntOrNull() ?: -1
            sh = f["height"]?.toIntOrNull() ?: -1
        }
        if (sw <= 0 || sh <= 0) { sw = -1; sh = -1 }
        val inanimate = f["inanimate"]?.trim().let { it == "TRUE" || it == "1" || it == "true" }
        return if (inanimate) crop(sheet, sw, sh, 0, false, false) else crop(sheet, sw, sh, frame, flip, false)
    }

    companion object {
        private fun defines(text: String?, prefix: String): List<String> =
            if (text == null) emptyList()
            else Regex("""^[ \t]*#[ \t]*define[ \t]+(${Regex.escape(prefix)}\w*)""", RegexOption.MULTILINE)
                .findAll(text).map { it.groupValues[1] }.distinct().toList()

        fun load(f: ProjectFiles): EventCatalog {
            val dir = "src/data/object_events/"
            val pointers = f.readText(dir + "object_event_graphics_info_pointers.h").orEmpty()
            val infoText = f.readText(dir + "object_event_graphics_info.h").orEmpty()
            val order = parsePointers(pointers)
            val structOf = order.associate { "OBJ_EVENT_GFX_${it.first}" to it.second }
            val ids = order.map { "OBJ_EVENT_GFX_${it.first}" }

            val tables = HashMap<String, ByteArray>()
            f.readBytes(dir + "object_event_pic_tables.h")?.let { tables["pic_tables"] = it }
            f.readBytes(dir + "object_event_graphics.h")?.let { tables["graphics"] = it }

            val gfxConst = f.readText("include/constants/event_objects.h")
            val zero = gfxConst?.let {
                Regex("""^[ \t]*#[ \t]*define[ \t]+(OBJ_EVENT_GFX_\w+)[ \t]+0[ \t]*(?://.*)?$""", RegexOption.MULTILINE).find(it)?.groupValues?.get(1)
            }

            val moveSrc = f.readText("src/event_object_movement.c").orEmpty()
            val facing = HashMap<String, String>()
            val at = moveSrc.indexOf("gInitialMovementTypeFacingDirections")
            if (at >= 0) {
                val end = moveSrc.indexOf("};", at).let { if (it < 0) moveSrc.length else it }
                for (m in Regex("""\[(\w+)\]\s*=\s*(DIR_\w+)""").findAll(moveSrc.substring(at, end))) facing[m.groupValues[1]] = m.groupValues[2]
            }

            val species = defines(f.readText("include/constants/species.h"), "SPECIES_")
                .map { it.removePrefix("SPECIES_") }
                .filter { n -> n != "NONE" && n != "EGG" && listOf("START", "END", "COUNT", "TAG", "NUM").none { n.contains(it) } }
            val maxObj = f.readText("include/constants/global.h")?.let {
                Regex("""#define\s+OBJECT_EVENT_TEMPLATES_COUNT\s+(\d+)""").find(it)?.groupValues?.get(1)?.toIntOrNull()
            } ?: 64

            return EventCatalog(
                files = f,
                gfxIds = ids,
                movements = defines(f.readText("include/constants/event_object_movement.h"), "MOVEMENT_TYPE_"),
                trainerTypes = defines(f.readText("include/constants/trainer_types.h"), "TRAINER_TYPE_"),
                species = species,
                flags = defines(f.readText("include/constants/flags.h"), "FLAG_"),
                maxObjects = maxObj,
                defaultGfx = zero ?: ids.firstOrNull() ?: "0",
                info = parseInfoBlocks(infoText),
                structOf = structOf,
                facing = facing,
                texts = OwTexts(tables),
            )
        }
    }
}
