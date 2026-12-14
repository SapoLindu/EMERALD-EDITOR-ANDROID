package com.sapolindu.emeraldeditor.map

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Um pedaço (até 64x64 blocos) do mapa já desenhado. bx/by em blocos. */
class MapChunk(val bx: Int, val by: Int, val wPx: Int, val hPx: Int, val image: ImageBitmap)

/** Todos os metatiles (primário + secundário) em grade, para o painel da direita. */
class MetatileSheet(val image: ImageBitmap, val cols: Int, val total: Int, val primaryCount: Int)

class MapView(val name: String, val layout: LayoutInfo, val chunks: List<MapChunk>, val sheet: MetatileSheet) {
    val wPx: Int get() = layout.width * 16
    val hPx: Int get() = layout.height * 16
}

/**
 * Editor de mapas, etapa 1: só visualização. Lê map_groups.json, layouts.json, os tilesets
 * (headers.h/graphics.h/metatiles.h) e o map.bin, e desenha o mapa como o Porymap.
 */
class MapsViewModel(app: Application) : AndroidViewModel(app) {

    var groups by mutableStateOf<List<MapGroup>>(emptyList()); private set
    var busy by mutableStateOf(true); private set
    var mapBusy by mutableStateOf(false); private set
    var message by mutableStateOf(""); private set
    var selected by mutableStateOf(""); private set
    var view by mutableStateOf<MapView?>(null); private set
    var expanded by mutableStateOf<Set<String>>(emptySet()); private set
    var selectedMetatile by mutableIntStateOf(0)

    private var loadedUri: Uri? = null
    private var files: SafFiles? = null
    private var cfg = ProjectCfg(false, false)
    private var layouts: Map<String, LayoutInfo> = emptyMap()
    private var loader: TilesetLoader? = null
    private var job: Job? = null

    private class Session(val renderer: MapRenderer, val sheet: MetatileSheet)

    private val sessions = object : LinkedHashMap<String, Session>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Session>?): Boolean = size > 6
    }

    fun load(uri: Uri) {
        if (loadedUri == uri) return
        loadedUri = uri
        val f = SafFiles(getApplication<Application>().contentResolver, uri)
        files = f
        busy = true
        message = ""
        viewModelScope.launch {
            try {
                val data = withContext(Dispatchers.IO) {
                    val c = ProjectCfg.parse(f.readText("porymap.project.cfg"))
                    val g = MapParsers.mapGroups(
                        f.readText("data/maps/map_groups.json") ?: throw MapLoadException("Não achei data/maps/map_groups.json.")
                    )
                    val l = MapParsers.layouts(
                        f.readText("data/layouts/layouts.json") ?: throw MapLoadException("Não achei data/layouts/layouts.json.")
                    )
                    Triple(c, g, l)
                }
                cfg = data.first
                layouts = data.third
                loader = TilesetLoader(f, cfg)
                groups = data.second
                expanded = data.second.take(1).map { it.label }.toSet()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: e.javaClass.simpleName
            }
            busy = false
        }
    }

    fun toggleGroup(label: String) {
        expanded = if (label in expanded) expanded - label else expanded + label
    }

    fun open(name: String) {
        selected = name
        job?.cancel()
        mapBusy = true
        message = ""
        job = viewModelScope.launch {
            try {
                view = withContext(Dispatchers.IO) { build(name) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                view = null
                message = e.message ?: e.javaClass.simpleName
            }
            mapBusy = false
        }
    }

    private fun build(name: String): MapView {
        val f = files ?: throw MapLoadException("Projeto não carregado.")
        val ld = loader ?: throw MapLoadException("Projeto não carregado.")
        val mapJson = MiniJson.parse(
            f.readText("data/maps/$name/map.json") ?: throw MapLoadException("Não achei data/maps/$name/map.json.")
        ).asObj() ?: throw MapLoadException("data/maps/$name/map.json inválido.")
        val layoutId = mapJson["layout"] as? String ?: throw MapLoadException("O map.json de $name não tem \"layout\".")
        val layout = layouts[layoutId] ?: throw MapLoadException("O layout $layoutId não está em layouts.json.")
        if (layout.width <= 0 || layout.height <= 0) throw MapLoadException("O layout $layoutId tem tamanho inválido.")

        val session = synchronized(sessions) {
            sessions.getOrPut(layout.primary + "|" + layout.secondary) {
                val p = ld.load(layout.primary, false)
                val s = ld.load(layout.secondary, true)
                val r = MapRenderer(cfg, p, s)
                val sh = r.renderSheet()
                Session(r, MetatileSheet(bitmap(sh.pixels, sh.wPx, sh.hPx), sh.cols, sh.total, cfg.primaryMetatiles))
            }
        }

        val blocks = MapParsers.blocks(f.readBytes(layout.blockdata), layout.width * layout.height)
        val chunks = session.renderer.renderMap(layout.width, layout.height, blocks)
            .map { MapChunk(it.bx, it.by, it.wPx, it.hPx, bitmap(it.pixels, it.wPx, it.hPx)) }
        return MapView(name, layout, chunks, session.sheet)
    }

    private fun bitmap(px: IntArray, w: Int, h: Int): ImageBitmap =
        Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
}
