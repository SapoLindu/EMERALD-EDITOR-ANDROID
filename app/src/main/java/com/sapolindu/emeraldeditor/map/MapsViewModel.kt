package com.sapolindu.emeraldeditor.map

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import com.sapolindu.emeraldeditor.ow.decodeIndexedPng
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/** Um pedaço (até 64x64 blocos) do mapa já desenhado. bx/by em blocos. */
class MapChunk(val bx: Int, val by: Int, val wPx: Int, val hPx: Int, val bitmap: Bitmap) {
    val image: ImageBitmap = bitmap.asImageBitmap()
}

enum class PanelTab(val title: String) { TILES("Tiles"), COLLISION("Colisão"), PREFABS("Prefabs"), DATA("Dados") }

/** Layout a criar junto com um mapa novo. */
class LayoutForm(val w: Int, val h: Int, val primary: String, val secondary: String)

/** EVENTS: modo Eventos. HEADER: modo Header (tela cheia, sem mapa). Nenhum dos dois desenha. */
enum class MapTool { MOVE, PENCIL, FILL, PICKER, SELECT, EVENTS, HEADER, CONNECTIONS, WILDS }

/**
 * Área de transferência. values: -1 = vazio. Copiada do mapa leva colisão/elevação (fromMap);
 * escolhida no painel de tiles leva só o metatile. col/row: posição no painel.
 */
class Stamp(val w: Int, val h: Int, val values: IntArray, val fromMap: Boolean, val col: Int = 0, val row: Int = 0)

/** Todos os metatiles (primário + secundário) em grade, para o painel da direita. */
class MetatileSheet(val image: ImageBitmap, val cols: Int, val total: Int, val primaryCount: Int)

class ConnStrip(val mapName: String, val spec: StripSpec, val image: ImageBitmap)

/** Faixa do vizinho para o editor de conexões: só a borda (7 blocos nos lados, 5 em cima/baixo), sem posição; [cw]x[ch] = tamanho do mapa vizinho inteiro. */
class ConnPreview(val direction: String, val mapName: String, val spec: StripSpec, val image: ImageBitmap, val cw: Int, val ch: Int)

class MapView(val name: String, val layout: LayoutInfo, val chunks: List<MapChunk>, val sheet: MetatileSheet, val strips: List<ConnStrip>,
    val blocks: IntArray, val renderer: MapRenderer,
    val border: IntArray) {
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
    var tool by mutableStateOf(MapTool.MOVE)

    /** base_game_version do projeto aberto (escolhe o ícone de Eventos, como o Porymap). */
    var gameVersion by mutableStateOf("pokeemerald"); private set

    /** Botão Eventos: entra no modo Eventos (as ferramentas de desenhar do mapa saem). */
    fun showEvents() {
        if (tool == MapTool.EVENTS) return
        endStroke()
        awaitingArea = null
        stamp = null
        tool = MapTool.EVENTS
    }

    /** Botão Map: volta ao modo Mapa (ferramenta Mover). */
    fun showMap() {
        if (tool != MapTool.EVENTS && tool != MapTool.HEADER && tool != MapTool.CONNECTIONS && tool != MapTool.WILDS) return
        endObjStroke()
        val fromConn = tool == MapTool.CONNECTIONS
        tool = MapTool.MOVE
        // as faixas de vizinhos do mapa são montadas ao abrir: refaz se as conexões mudaram
        if (fromConn && connsDirty && selected.isNotEmpty()) {
            connsDirty = false
            open(selected)
        }
    }

    /** Botão Connections: abre o editor de conexões do mapa (aba Connections do Porymap). */
    fun showConnections() {
        if (tool == MapTool.CONNECTIONS) return
        endStroke()
        endObjStroke()
        awaitingArea = null
        stamp = null
        tool = MapTool.CONNECTIONS
    }

    /** Botão Header: abre o formulário do cabeçalho do mapa (como o Header do Porymap). */
    fun showHeader() {
        if (tool == MapTool.HEADER) return
        endStroke()
        endObjStroke()
        awaitingArea = null
        stamp = null
        tool = MapTool.HEADER
    }

    /** Botão Wilds: abre a tela de Wild Pokémon do mapa (abas por tipo de encontro + tabela, como o Porymap). */
    fun showWilds() {
        if (tool == MapTool.WILDS) return
        endStroke()
        endObjStroke()
        awaitingArea = null
        stamp = null
        tool = MapTool.WILDS
        loadWilds()
    }
    /** Muda a cada edição para a tela redesenhar. */
    var revision by mutableIntStateOf(0); private set
    /** Mapas editados (só na memória, ainda não grava no projeto), por caminho do map.bin. */
    private val edited = ConcurrentHashMap<String, IntArray>()
    private var files: SafFiles? = null
    private var cfg = ProjectCfg(false, false)
    private var cfgRaw: String? = null
    private var layouts: Map<String, LayoutInfo> = emptyMap()
    private var loader: TilesetLoader? = null
    private var job: Job? = null

    private class Session(val renderer: MapRenderer, val sheet: MetatileSheet)

    private val sessions = object : LinkedHashMap<String, Session>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Session>?): Boolean = size > 6
    }

    /** Ações que o desfazer entende. */
    private sealed class Edit
    private class Blocks(val path: String, val idx: IntArray, val before: IntArray, val after: IntArray) : Edit()
    private class Border(val path: String, val before: IntArray, val after: IntArray) : Edit()
    private class MapLayout(val map: String, val before: String, val after: String) : Edit()
    private class Tilesets(val id: String, val before: Pair<String, String>, val after: Pair<String, String>) : Edit()
    private class Objects(val map: String, val before: List<ObjEvent>, val after: List<ObjEvent>, val selBefore: Int, val selAfter: Int) : Edit()
    private class HeaderEdit(val map: String, val before: MapHeader, val after: MapHeader) : Edit()
    private class WildEdit(val map: String, val before: List<WildGroup>, val after: List<WildGroup>) : Edit()
    /** Conexões: uma jogada pode mexer em vários mapas (o vizinho, com o espelho ligado). */
    private class ConnEdit(val before: Map<String, List<MapConnection>>, val after: Map<String, List<MapConnection>>) : Edit()
    private class Evs(val map: String, val before: List<GEvent>, val after: List<GEvent>, val selBefore: Int, val selAfter: Int) : Edit()
    private class History { val undo = ArrayList<Edit>(); val redo = ArrayList<Edit>() }

    // Sem limite de tamanho; um histórico por mapa, mantido ao trocar de mapa e depois de salvar.
    private val histories = HashMap<String, History>()
    private var pendingMap = ""
    private val mapLayout = ConcurrentHashMap<String, String>()
    private val tilesets = ConcurrentHashMap<String, Pair<String, String>>()
    private val borders = ConcurrentHashMap<String, IntArray>()
    private val savedLayout = HashMap<String, String>()
    private val savedTilesets = HashMap<String, Pair<String, String>>()
    private val savedBorders = HashMap<String, IntArray>()
    var showBorder by mutableStateOf(false)
    /** Grade de blocos (16x16) por cima do mapa; só aparece nas telas Map e Eventos. */
    var showGrid by mutableStateOf(false)
    var layoutIds by mutableStateOf<List<String>>(emptyList()); private set
    var tilesetNames by mutableStateOf(emptyList<String>() to emptyList<String>()); private set

    // ───────────────────────── Header do mapa (campos do topo do map.json) ─────────────────────────

    var header by mutableStateOf<MapHeader?>(null); private set
    var headerLists by mutableStateOf<HeaderLists?>(null); private set
    /** enable_map_allow_flags: mostra Allow Running/Biking/Escaping. */
    var headerAllowFlags by mutableStateOf(true); private set
    /** enable_floor_number: mostra o Floor Number. */
    var headerFloor by mutableStateOf(false); private set
    private val headerByMap = HashMap<String, MapHeader>()
    private val savedHeaders = HashMap<String, MapHeader>()

    private fun headerOf(name: String): MapHeader = headerByMap[name] ?: MapHeaders.parse(mapJson(name))

    /** Troca o header do mapa aberto; entra no desfazer e no Salvar. */
    fun updateHeader(h: MapHeader) {
        val v = view ?: return
        val before = header ?: return
        if (before == h) return
        endStroke()
        savedHeaders.getOrPut(v.name) { before }
        push(v.name, HeaderEdit(v.name, before, h))
        headerByMap[v.name] = h
        header = h
        refresh()
    }

    // ───────────────────────── Wild Pokémon (src/data/wild_encounters.json) ─────────────────────────

    /** Tipos de encontro (land_mons, water_mons...) e limites; null até carregar (ou se o arquivo não abriu). */
    var wildDoc by mutableStateOf<WildDoc?>(null); private set
    var wildError by mutableStateOf(""); private set
    var wildLoading by mutableStateOf(false); private set
    /** Muda a cada edição/desfazer para a tela redesenhar. */
    var wildRev by mutableIntStateOf(0); private set
    private val wildByMap = HashMap<String, List<WildGroup>>()
    private val savedWild = HashMap<String, List<WildGroup>>()
    private var wildTried = false

    private fun loadWilds() {
        val f = files ?: return
        if (wildTried || wildLoading) return
        wildTried = true
        wildLoading = true
        viewModelScope.launch {
            try {
                val d = withContext(Dispatchers.IO) { WildData.load(f) }
                wildDoc = d
                wildError = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                wildError = e.message ?: e.javaClass.simpleName
            }
            wildLoading = false
        }
    }

    /** Grupos do mapa aberto, já com as edições ainda não salvas. */
    fun wildGroups(): List<WildGroup> {
        val v = view ?: return emptyList()
        val l = wildByMap[v.name] ?: wildDoc?.byMap?.get(mapConsts[v.name].orEmpty()).orEmpty()
        return cfWild(l)
    }

    /** Ajusta [l] aos tipos atuais (depois do Configure JSON, ou ao desfazer uma edição antiga). */
    private fun cfWild(l: List<WildGroup>): List<WildGroup> = wildDoc?.let { WildData.conform(l, it) } ?: l

    /** Grupo + tipo a mostrar quando a tela de Wilds abrir o mapa (vem da busca por espécie); a tela limpa depois de usar. */
    var wildFocus by mutableStateOf<Pair<String, String>?>(null)

    /** Há mudança nos tipos (Configure JSON) ainda não salva. */
    private var wildFieldsDirty = false

    /** Todos os mapas com wilds (nome do mapa -> grupos), já com as edições ainda não salvas: base da busca por espécie. */
    fun wildAllGroups(): List<Pair<String, List<WildGroup>>> {
        val d = wildDoc ?: return emptyList()
        val out = ArrayList<Pair<String, List<WildGroup>>>()
        val done = HashSet<String>()
        for ((c, l) in d.byMap) {
            val name = mapNameOf(c) ?: c
            if (!done.add(name)) continue
            out += name to WildData.conform(wildByMap[name] ?: l, d)
        }
        for ((m, l) in wildByMap) if (done.add(m)) out += m to WildData.conform(l, d)
        return out.filter { it.second.isNotEmpty() }
    }

    /**
     * Configure JSON: troca a lista de tipos de encontro (afeta todos os mapas: tipo apagado perde as tabelas, tipo com
     * mais/menos slots ganha/perde slots em todo mapa). Vai no Salvar; não entra no Desfazer (só se aplica ao confirmar).
     */
    fun updateWildFields(fields: List<WildField>) {
        val d = wildDoc ?: return
        if (fields == d.fields) return
        endStroke()
        val nd = WildData.withFields(d, fields)
        wildDoc = nd
        for ((m, l) in wildByMap.toList()) wildByMap[m] = WildData.conform(l, nd)
        wildFieldsDirty = true
        wildRev++
        refresh()
    }

    /** O label já existe em outro mapa (ou neste)? O Porymap exige identificador único. */
    fun wildLabelTaken(label: String): Boolean {
        val d = wildDoc ?: return false
        val v = view ?: return false
        val c = mapConsts[v.name].orEmpty()
        return d.byMap.any { (k, l) -> k != c && l.any { it.label == label } } ||
            wildGroups().any { it.label == label } ||
            wildByMap.any { (m, l) -> m != v.name && l.any { it.label == label } }
    }

    /** Troca os grupos do mapa aberto; entra no desfazer e no Salvar. */
    fun updateWilds(list: List<WildGroup>) {
        val v = view ?: return
        val before = wildGroups()
        if (before == list) return
        endStroke()
        savedWild.getOrPut(v.name) { before }
        push(v.name, WildEdit(v.name, before, list))
        wildByMap[v.name] = list
        wildRev++
        refresh()
    }

    private var wildIcons: WildIcons? = null

    /** Ícone do Pokémon (graphics/pokemon/.../icon.png) para a tabela de wild; null se o projeto não tem. */
    suspend fun wildIcon(species: String): ImageBitmap? {
        val f = files ?: return null
        val l = wildIcons?.takeIf { it.owner === f } ?: WildIcons(f).also { wildIcons = it }
        return l.icon(species)
    }

    // ───────────────────────── Connections (conexões do map.json) ─────────────────────────

    /** Conexões do mapa aberto (todas, inclusive dive/emerge). */
    var conns by mutableStateOf<List<MapConnection>>(emptyList()); private set
    var connSel by mutableIntStateOf(-1)
    /** "Mirror connecting maps" do Porymap: a mesma mudança vai para o mapa vizinho. */
    var mirrorConns by mutableStateOf(true)
    private val connsByMap = HashMap<String, List<MapConnection>>()
    private val savedConns = HashMap<String, List<MapConnection>>()
    private var connsDirty = false

    private class ConnTx(val lists: HashMap<String, List<MapConnection>>, val before: Map<String, List<MapConnection>>)

    private fun connsOf(name: String): List<MapConnection> = connsByMap[name] ?: MapParsers.connections(mapJson(name))

    /** Lê (fora da thread da tela) as conexões dos mapas envolvidos, roda [block] e registra o resultado como uma jogada do Desfazer. */
    private fun connOp(extra: List<String?>, block: (ConnTx, String) -> Int?) {
        val a = view?.name ?: return
        val names = (listOf(a) + extra.filterNotNull()).distinct()
        viewModelScope.launch {
            val loaded = try {
                withContext(Dispatchers.IO) { names.associateWith { n -> constOf(n); connsOf(n) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Não consegui ler as conexões: ${e.message}")
                return@launch
            }
            if (view?.name != a) return@launch
            val tx = ConnTx(HashMap(loaded), loaded)
            val sel = block(tx, a) ?: return@launch
            commitConns(tx, sel)
        }
    }

    private fun commitConns(tx: ConnTx, sel: Int) {
        val v = view ?: return
        val changed = tx.lists.filter { (n, l) -> l != tx.before[n] }
        if (changed.isEmpty()) return
        endStroke()
        for ((n, _) in changed) savedConns.getOrPut(n) { tx.before[n]!! }
        for ((n, l) in changed) connsByMap[n] = l
        push(v.name, ConnEdit(changed.keys.associateWith { tx.before[it]!! }, changed))
        conns = connsByMap[v.name] ?: conns
        connSel = sel.coerceIn(-1, conns.size - 1)
        connsDirty = true
        refresh()
    }

    /** Acha, no mapa [b], a conexão espelho de [old] (que vive em [a]); troca por [f] (null remove). Devolve a espelho antiga. */
    private fun mirrorEdit(tx: ConnTx, a: String, b: String, old: MapConnection, f: (MapConnection) -> MapConnection?): MapConnection? {
        val ca = mapConsts[a] ?: return null
        val lb = tx.lists[b] ?: return null
        val k = lb.indexOfFirst { it.mapId == ca && it.direction == MapConn.opposite(old.direction) && it.offset == -old.offset }
        if (k < 0) return null
        val nl = lb.toMutableList()
        val r = f(lb[k])
        if (r == null) nl.removeAt(k) else nl[k] = r
        tx.lists[b] = nl
        return lb[k]
    }

    /** Altera a conexão [i] do mapa aberto; [change] recebe a lista editável e o nome do vizinho. */
    private fun editConn(i: Int, extra: List<String?>, change: (ConnTx, String, MapConnection, MutableList<MapConnection>, String?) -> Unit) {
        val c = conns.getOrNull(i) ?: return
        val b = mapNameOf(c.mapId)
        connOp(listOf(b) + extra) { tx, a ->
            val la = tx.lists[a]!!.toMutableList()
            if (la.getOrNull(i) != c) return@connOp null
            change(tx, a, c, la, b)
            tx.lists[a] = la
            i
        }
    }

    /** Offset. Espelho: o vizinho recebe −offset. */
    fun moveConn(i: Int, offset: Int) {
        val c = conns.getOrNull(i) ?: return
        if (c.offset == offset) return
        editConn(i, emptyList()) { tx, a, old, la, b ->
            la[i] = old.copy(offset = offset)
            if (mirrorConns && b != null) mirrorEdit(tx, a, b, old) { it.copy(offset = -offset) }
            Unit
        }
    }

    /** Direção: ao trocar entre horizontal e vertical o offset volta a 0 (como o Porymap). */
    fun setConnDirection(i: Int, direction: String) {
        val c = conns.getOrNull(i) ?: return
        if (c.direction == direction || !MapConn.isCardinal(direction) || !MapConn.isCardinal(c.direction)) return
        val off = if (MapConn.isHorizontal(c.direction) != MapConn.isHorizontal(direction)) 0 else c.offset
        editConn(i, emptyList()) { tx, a, old, la, b ->
            la[i] = old.copy(direction = direction, offset = off)
            if (mirrorConns && b != null) mirrorEdit(tx, a, b, old) { it.copy(direction = MapConn.opposite(direction), offset = -off) }
            Unit
        }
    }

    /** Mapa de destino: o offset volta a 0 e o espelho vai para o novo vizinho. */
    fun setConnMap(i: Int, mapName: String) {
        val c = conns.getOrNull(i) ?: return
        if (mapNameOf(c.mapId) == mapName) return
        editConn(i, listOf(mapName)) { tx, a, old, la, b ->
            val newConst = mapConsts[mapName] ?: return@editConn
            val me = mapConsts[a] ?: return@editConn
            la[i] = old.copy(mapId = newConst, offset = 0)
            if (mirrorConns && b != null) {
                val gone = mirrorEdit(tx, a, b, old) { null }
                if (gone != null) {
                    val ln = (tx.lists[mapName] ?: emptyList()).toMutableList()
                    ln.add(MapConnection(MapConn.opposite(old.direction), me, 0, gone.extra))
                    tx.lists[mapName] = ln
                }
            }
        }
    }

    fun addConn(direction: String, mapName: String) {
        connOp(listOf(mapName)) { tx, a ->
            val newConst = mapConsts[mapName] ?: return@connOp null
            val me = mapConsts[a] ?: return@connOp null
            val la = tx.lists[a]!!.toMutableList()
            la.add(MapConnection(direction, newConst, 0))
            tx.lists[a] = la
            if (mirrorConns) {
                val lb = (tx.lists[mapName] ?: emptyList()).toMutableList()
                lb.add(MapConnection(MapConn.opposite(direction), me, 0))
                tx.lists[mapName] = lb
            }
            la.size - 1
        }
    }

    fun removeConn(i: Int) {
        editConn(i, emptyList()) { tx, a, old, la, b ->
            la.removeAt(i)
            if (mirrorConns && b != null) mirrorEdit(tx, a, b, old) { null }
            Unit
        }
    }

    /** Faixas dos vizinhos das conexões [list] (null onde não dá: dive/emerge, mapa não achado). Roda fora da thread da tela. */
    suspend fun connPreviews(list: List<MapConnection>): List<ConnPreview?> = withContext(Dispatchers.IO) {
        list.map { c ->
            try {
                val other = mapNameOf(c.mapId) ?: return@map null
                val l = layoutOf(other, mapJson(other))
                val spec = MapConn.crop(c.direction, l.width, l.height) ?: return@map null
                val px = sessionOf(l).renderer.renderCrop(blocksOf(l), l.width, spec)
                ConnPreview(c.direction, other, spec, bitmap(px, spec.w * 16, spec.h * 16), l.width, l.height)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }

    // ───────────────────────── Eventos (object_events do map.json) ─────────────────────────

    var catalog by mutableStateOf<EventCatalog?>(null); private set
    var objects by mutableStateOf<List<ObjEvent>>(emptyList()); private set
    var selectedObj by mutableIntStateOf(-1); private set
    var enabledEventTypes by mutableStateOf(listOf("Object")); private set

    // Outros eventos do mapa aberto: warp, trigger, weather, sign, hidden item, secret base, heal location.
    // Ficam sempre na ordem warp_events, coord_events, bg_events, heal (o índice do warp = dest_warp_id).
    var events by mutableStateOf<List<GEvent>>(emptyList()); private set
    var selectedEv by mutableIntStateOf(-1); private set
    var eventLists by mutableStateOf<EventLists?>(null); private set

    /** Tipo pedido no botão + ("Object", "Warp", "Sign"...). */
    var addType by mutableStateOf("Object")

    private val eventsByMap = HashMap<String, List<GEvent>>()
    private val savedEvents = HashMap<String, List<GEvent>>()
    private val mapConsts = HashMap<String, String>()
    private var evCfg = EvCfg()
    private var openConst = ""
    private var healAll: List<GEvent> = emptyList()
    private var healText: String? = null
    private var healBroken = false
    private val healPath = "src/data/heal_locations.json"

    /** Opções do projeto que mudam os campos (quantidade/itemfinder do Hidden Item, respawn do Heal Location). */
    val evOptions: EvCfg get() = evCfg

    /** O botão + pede um objeto novo; o mapa responde com o bloco do centro da tela (como o Porymap). */
    var addRequest by mutableStateOf(false)

    /** Muda quando um sprite termina de carregar, para a tela redesenhar. */
    var spriteRev by mutableIntStateOf(0); private set

    private val objectsByMap = HashMap<String, List<ObjEvent>>()
    private val savedObjects = HashMap<String, List<ObjEvent>>()
    private var objKey = ""
    private var defaultElevation = 3
    private var typedObjects = false
    private val sprites = HashMap<String, ImageBitmap?>()
    private val spriteAsked = HashSet<String>()

    private fun objectsOf(name: String): List<ObjEvent> = objectsByMap[name] ?: MapEvents.parseObjects(mapJson(name))

    private fun applyEventCfg(text: String) {
        fun flag(k: String, def: Boolean) =
            Regex("(?m)^" + k + "\\s*=\\s*(\\S+)").find(text)?.groupValues?.get(1)?.let { it == "1" || it.equals("true", true) } ?: def
        val fr = cfg.firered
        defaultElevation = Regex("(?m)^default_elevation\\s*=\\s*(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 3
        typedObjects = flag("enable_event_clone_object", fr)
        headerAllowFlags = flag("enable_map_allow_flags", cfg.version != "pokeruby")
        headerFloor = flag("enable_floor_number", fr)
        evCfg = EvCfg(
            hiddenQty = flag("enable_hidden_item_quantity", fr),
            hiddenUnderfoot = flag("enable_hidden_item_requires_itemfinder", fr),
            healRespawn = flag("enable_heal_location_respawn_data", fr),
        )
        enabledEventTypes = buildList {
            add("Object")
            if (typedObjects) add("Clone Object")
            add("Warp")
            add("Trigger")
            if (flag("enable_event_weather_trigger", !fr)) add("Weather Trigger")
            add("Sign")
            add("Hidden Item")
            if (flag("enable_event_secret_base", !fr)) add("Secret Base")
            add("Heal Location")
        }
    }

    fun spriteOf(gfx: String, movement: String): ImageBitmap? = sprites["$gfx|$movement"]

    /** Carrega o sprite fora da thread da tela; spriteRev muda quando ficar pronto. */
    fun requestSprite(gfx: String, movement: String) {
        val cat = catalog ?: return
        if (gfx.isEmpty() || !spriteAsked.add("$gfx|$movement")) return
        viewModelScope.launch {
            val img = withContext(Dispatchers.IO) {
                cat.sprite(gfx, movement)?.takeIf { it.w > 0 && it.h > 0 }?.let { s ->
                    Bitmap.createBitmap(s.w, s.h, Bitmap.Config.ARGB_8888).also { it.setPixels(s.argb, 0, s.w, 0, 0, s.w, s.h) }.asImageBitmap()
                }
            }
            sprites["$gfx|$movement"] = img
            spriteRev++
        }
    }

    /** Fecha a ação em andamento (arrastar/digitar) como um passo do desfazer. */
    fun endObjStroke() {
        objKey = ""
    }

    private fun commitObjects(after: List<ObjEvent>, sel: Int, key: String) {
        val v = view ?: return
        val before = objects
        if (before == after && sel == selectedObj) return
        endStroke()
        savedObjects.getOrPut(v.name) { before }
        val h = histories.getOrPut(v.name) { History() }
        val last = h.undo.lastOrNull()
        if (key.isNotEmpty() && key == objKey && last is Objects && last.map == v.name) {
            h.undo[h.undo.size - 1] = Objects(v.name, last.before, after, last.selBefore, sel)
            h.redo.clear()
        } else {
            push(v.name, Objects(v.name, before, after, selectedObj, sel))
        }
        objKey = key
        objectsByMap[v.name] = after
        objects = after
        selectedObj = sel
        if (sel >= 0) selectedEv = -1
        revision++
        refresh()
    }

    fun objectAt(x: Int, y: Int): Int = objects.indexOfLast { it.x == x && it.y == y }

    /** Toque no mapa (modo Eventos): objeto primeiro, depois os outros eventos; vazio desmarca. */
    fun tapObject(x: Int, y: Int) {
        val o = objectAt(x, y)
        if (o >= 0) {
            selectedObj = o
            selectedEv = -1
            return
        }
        selectedObj = -1
        selectedEv = eventAt(x, y)
    }

    fun selectObject(i: Int) {
        selectedObj = i.coerceIn(-1, objects.size - 1)
        if (selectedObj >= 0) selectedEv = -1
    }

    fun addObject(x: Int, y: Int) {
        val c = catalog
        val v = view ?: return
        if (c == null || mapBusy) return
        if (objects.size >= c.maxObjects) {
            toast("Limite de ${c.maxObjects} objetos neste mapa.")
            return
        }
        val typed = typedObjects || objects.any { "type" in it.extra || it.raw != null }
        val e = ObjEvent(
            gfx = c.defaultGfx,
            x = x.coerceIn(0, v.layout.width - 1), y = y.coerceIn(0, v.layout.height - 1),
            elevation = defaultElevation,
            movement = c.movements.firstOrNull() ?: "0",
            trainerType = c.trainerTypes.firstOrNull() ?: "0",
            extra = if (typed) mapOf("type" to "object") else emptyMap(),
        )
        commitObjects(objects + e, objects.size, "")
    }

    fun moveObject(i: Int, x: Int, y: Int) {
        val v = view ?: return
        val o = objects.getOrNull(i)?.takeIf { it.movable } ?: return
        val nx = x.coerceIn(0, v.layout.width - 1)
        val ny = y.coerceIn(0, v.layout.height - 1)
        if (o.x == nx && o.y == ny) return
        val moved = if (o.isClone) MapEvents.cloneSet(MapEvents.cloneSet(o, "x", nx), "y", ny) else o.copy(x = nx, y = ny)
        commitObjects(objects.toMutableList().also { it[i] = moved }, i, "drag:$i")
    }

    fun updateObject(i: Int, key: String, change: (ObjEvent) -> ObjEvent) {
        val o = objects.getOrNull(i)?.takeIf { it.editable } ?: return
        commitObjects(objects.toMutableList().also { it[i] = change(o) }, i, "f:$i:$key")
    }

    fun deleteObject(i: Int) {
        if (i !in objects.indices) return
        val after = objects.toMutableList().also { it.removeAt(i) }
        commitObjects(after, minOf(i, after.size - 1), "")
    }

    // ───────────────────────── Outros eventos (warp, trigger, sign, ...) ─────────────────────────

    /** Nomes de todos os mapas do projeto, para os seletores de mapa. */
    val mapNames: List<String> get() = groups.flatMap { it.maps }

    private fun mapKey(s: String) = s.uppercase().filter { it.isLetterOrDigit() }
    private var nameIndex: Map<String, String> = emptyMap()
    private var nameIndexOf: List<MapGroup>? = null

    /** MAP_PETALBURG_CITY -> PetalburgCity (a mesma comparação que desenha as conexões). Null se não achar. */
    fun mapNameOf(constant: String): String? {
        if (constant.isEmpty()) return null
        if (nameIndexOf !== groups) {
            nameIndex = groups.flatMap { it.maps }.associateBy { mapKey(it) }
            nameIndexOf = groups
        }
        return nameIndex[mapKey(constant.removePrefix("MAP_"))]
    }

    private fun constOf(name: String): String {
        mapConsts[name]?.let { return it }
        val c = mapJson(name)["id"] as? String ?: ""
        mapConsts[name] = c
        return c
    }

    /** Lê a constante (MAP_...) do mapa [name] fora da thread da tela e entrega em [then]. */
    fun withMapConst(name: String, then: (String) -> Unit) {
        viewModelScope.launch {
            val c = try {
                withContext(Dispatchers.IO) { constOf(name) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Não consegui ler o mapa $name: ${e.message}")
                return@launch
            }
            if (c.isEmpty()) toast("O map.json de $name não tem \"id\".") else then(c)
        }
    }

    private fun eventsOf(name: String): List<GEvent> {
        eventsByMap[name]?.let { return it }
        val json = mapJson(name)
        val c = json["id"] as? String ?: ""
        mapConsts[name] = c
        return (MapEventsMore.parse(json, evCfg) + MapEventsMore.healOf(healAll, c)).sortedBy { MapEventsMore.rank(it) }
    }

    fun eventAt(x: Int, y: Int): Int = events.indexOfLast { it.x == x && it.y == y }

    fun selectEvent(i: Int) {
        selectedEv = i.coerceIn(-1, events.size - 1)
        if (selectedEv >= 0) selectedObj = -1
    }

    /** O item selecionado (objeto ou outro evento) está no bloco (x, y)? Só ele pode ser arrastado. */
    fun selectionAt(x: Int, y: Int): Boolean {
        val o = objects.getOrNull(selectedObj)
        if (o != null) return o.x == x && o.y == y
        val e = events.getOrNull(selectedEv) ?: return false
        return e.x == x && e.y == y
    }

    fun moveSelected(x: Int, y: Int) {
        if (selectedObj >= 0) moveObject(selectedObj, x, y) else if (selectedEv >= 0) moveEvent(selectedEv, x, y)
    }

    /** Número do evento na tabela do tipo dele: Warp começa em 0 (é o dest_warp_id); os outros em 1. */
    fun eventNumber(i: Int): Int {
        val e = events.getOrNull(i) ?: return 0
        val n = events.take(i).count { it.type == e.type }
        return if (e.type == EvType.WARP) n else n + 1
    }

    private fun commitEvents(after: List<GEvent>, sel: Int, key: String) {
        val v = view ?: return
        val before = events
        if (before == after && sel == selectedEv) return
        endStroke()
        savedEvents.getOrPut(v.name) { before }
        val h = histories.getOrPut(v.name) { History() }
        val last = h.undo.lastOrNull()
        if (key.isNotEmpty() && key == objKey && last is Evs && last.map == v.name) {
            h.undo[h.undo.size - 1] = Evs(v.name, last.before, after, last.selBefore, sel)
            h.redo.clear()
        } else {
            push(v.name, Evs(v.name, before, after, selectedEv, sel))
        }
        objKey = key
        eventsByMap[v.name] = after
        events = after
        selectedEv = sel
        if (sel >= 0) selectedObj = -1
        revision++
        refresh()
    }

    fun addEvent(type: EvType, x: Int, y: Int) {
        val v = view ?: return
        if (mapBusy) return
        if (type == EvType.HEAL && healBroken) {
            toast("Não consegui ler $healPath; corrija o arquivo antes de criar Heal Location.")
            return
        }
        val healIds = (healAll + events).filter { it.type == EvType.HEAL }.map { it.get("id") }.toSet()
        val e = MapEventsMore.newEvent(
            type, x.coerceIn(0, v.layout.width - 1), y.coerceIn(0, v.layout.height - 1),
            openConst, v.name, eventLists, catalog?.flags.orEmpty(), healIds,
        )
        val all = (events + e).sortedBy { MapEventsMore.rank(it) }
        commitEvents(all, all.lastIndexOf(e), "")
    }

    fun updateEvent(i: Int, key: String, change: (GEvent) -> GEvent) {
        val e = events.getOrNull(i)?.takeIf { it.editable } ?: return
        commitEvents(events.toMutableList().also { it[i] = change(e) }, i, "e:$i:$key")
    }

    fun moveEvent(i: Int, x: Int, y: Int) {
        val v = view ?: return
        val e = events.getOrNull(i)?.takeIf { it.editable } ?: return
        val nx = x.coerceIn(0, v.layout.width - 1)
        val ny = y.coerceIn(0, v.layout.height - 1)
        if (e.x == nx && e.y == ny) return
        commitEvents(events.toMutableList().also { it[i] = e.copy(x = nx, y = ny) }, i, "edrag:$i")
    }

    fun deleteEvent(i: Int) {
        if (i !in events.indices) return
        val after = events.toMutableList().also { it.removeAt(i) }
        commitEvents(after, minOf(i, after.size - 1), "")
    }

    fun addClone(x: Int, y: Int) {
        val c = catalog
        val v = view ?: return
        if (c == null || mapBusy) return
        if (objects.size >= c.maxObjects) {
            toast("Limite de ${c.maxObjects} objetos neste mapa.")
            return
        }
        val e = MapEvents.newClone(c.defaultGfx, x.coerceIn(0, v.layout.width - 1), y.coerceIn(0, v.layout.height - 1), openConst)
        commitObjects(objects + e, objects.size, "")
    }

    fun updateClone(i: Int, key: String, change: (ObjEvent) -> ObjEvent) {
        val o = objects.getOrNull(i)?.takeIf { it.isClone } ?: return
        commitObjects(objects.toMutableList().also { it[i] = change(o) }, i, "c:$i:$key")
    }

    /** Botão +: cria no bloco (x, y) o tipo escolhido na tabelinha (addType). */
    fun addAt(x: Int, y: Int) {
        when (val t = addType) {
            "Object" -> addObject(x, y)
            "Clone Object" -> addClone(x, y)
            else -> EvType.ofTitle(t)?.let { addEvent(it, x, y) }
        }
    }

    /** Duplo toque num Warp do mapa: vai para o mapa de destino. Devolve false se não há warp no bloco. */
    fun followWarp(x: Int, y: Int): Boolean {
        val i = events.indexOfLast { it.type == EvType.WARP && it.x == x && it.y == y }
        if (i < 0) return false
        goToWarp(i)
        return true
    }

    /**
     * Abre o mapa de destino do warp [i] e seleciona o warp ligado (dest_warp_id), se ele existir.
     * Se o mapa ainda não tem o warp de volta, abre o mapa do mesmo jeito.
     */
    fun goToWarp(i: Int) {
        val w = events.getOrNull(i)?.takeIf { it.type == EvType.WARP } ?: return
        val c = w.get("dest_map")
        val name = mapNameOf(c)
        if (name == null) {
            toast(if (c.isEmpty()) "Este warp não tem mapa de destino." else "Não achei o mapa $c neste projeto.")
            return
        }
        open(name, w.get("dest_warp_id").trim().toIntOrNull() ?: -1)
    }

    private fun warpIndex(list: List<GEvent>, n: Int): Int {
        if (n < 0) return -1
        var k = 0
        for ((i, e) in list.withIndex()) if (e.type == EvType.WARP) { if (k == n) return i; k++ }
        return -1
    }

    private fun toast(text: String) = Toast.makeText(getApplication<Application>(), text, Toast.LENGTH_LONG).show()

    private fun push(map: String, e: Edit) {
        objKey = ""
        val h = histories.getOrPut(map) { History() }
        h.undo.add(e)
        h.redo.clear()
    }

    private fun applyData(e: Edit, back: Boolean) {
        if (e is MapLayout) mapLayout[e.map] = if (back) e.before else e.after
        if (e is Tilesets) tilesets[e.id] = if (back) e.before else e.after
    }

    fun setLayout(id: String) {
        val v = view ?: return
        if (id == v.layout.id || mapBusy) return
        savedLayout.getOrPut(v.name) { v.layout.id }
        change(MapLayout(v.name, v.layout.id, id))
    }

    fun setTilesets(primary: String, secondary: String) {
        val l = view?.layout ?: return
        val old = l.primary to l.secondary
        if (old == primary to secondary || mapBusy) return
        savedTilesets.getOrPut(l.id) { old }
        change(Tilesets(l.id, old, primary to secondary))
    }

    /** Só registra a troca se o mapa abrir com os dados novos; senão volta ao que era. */
    private fun change(e: Edit) {
        endStroke()
        val name = view?.name ?: return
        applyData(e, false)
        mapBusy = true
        job = viewModelScope.launch {
            try {
                view = withContext(Dispatchers.IO) { build(name) }
                push(name, e)
            } catch (ex: CancellationException) {
                applyData(e, true)
                throw ex
            } catch (ex: Exception) {
                applyData(e, true)
                toast("Não deu para trocar: ${ex.message}")
            }
            mapBusy = false
            refresh()
        }
    }

    /** Põe o metatile escolhido num dos 4 blocos da borda (0..3). */
    fun setBorder(i: Int) {
        val v = view ?: return
        val value = (v.border[i] and 0xFC00) or selectedMetatile
        if (mapBusy || selectedMetatile >= v.sheet.total || value == v.border[i]) return
        endStroke()
        val old = v.border.copyOf()
        savedBorders.getOrPut(v.layout.border) { old }
        v.border[i] = value
        borders[v.layout.border] = v.border
        push(v.name, Border(v.layout.border, old, v.border.copyOf()))
        revision++
        refresh()
    }

    fun borderImage(v: MapView): ImageBitmap {
        val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        v.border.forEachIndexed { i, b -> bmp.setPixels(v.renderer.metatile(b and 0x3FF), 0, 16, i % 2 * 16, i / 2 * 16, 16, 16) }
        return bmp.asImageBitmap()
    }

    private val saved = HashMap<String, IntArray>()
    private val pending = LinkedHashMap<Int, Int>()
    private var pendingPath = ""
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set
    var unsaved by mutableStateOf(false); private set
    private var saving = false

    private fun refresh() {
        val h = view?.let { histories[it.name] }
        canUndo = h?.undo?.isNotEmpty() == true
        canRedo = h?.redo?.isNotEmpty() == true
        unsaved = saved.any { (path, old) -> edited[path]?.contentEquals(old) == false } ||
            savedBorders.any { (path, old) -> borders[path]?.contentEquals(old) == false } ||
            savedLayout.any { (map, old) -> mapLayout[map] != old } ||
            savedTilesets.any { (id, old) -> tilesets[id] != old } ||
            savedObjects.any { (map, old) -> objectsByMap[map] != old } ||
            savedEvents.any { (map, old) -> eventsByMap[map] != old } ||
            savedHeaders.any { (map, old) -> headerByMap[map] != old } ||
            savedConns.any { (map, old) -> connsByMap[map] != old } ||
            savedWild.any { (map, old) -> wildByMap[map] != old } ||
            wildFieldsDirty
    }

    private fun track(path: String, i: Int, before: Int) {
        if (pendingPath != path) endStroke()
        pendingPath = path
        pendingMap = view?.name ?: ""
        pending.getOrPut(i) { before }
    }

    /** Fecha a ação em andamento como um passo do desfazer. */
    fun endStroke() {
        val now = edited[pendingPath]
        if (pending.isNotEmpty() && now != null) {
            val idx = pending.keys.toIntArray()
            push(pendingMap, Blocks(pendingPath, idx, pending.values.toIntArray(), IntArray(idx.size) { now[idx[it]] }))
        }
        pending.clear()
        refresh()
    }

    fun undo() = step(true)

    fun redo() = step(false)

    private fun step(back: Boolean) {
        endStroke()
        objKey = ""
        val v = view ?: return
        if (mapBusy) return
        val h = histories[v.name] ?: return
        val from = if (back) h.undo else h.redo
        if (from.isEmpty()) return
        val e = from.removeAt(from.size - 1)
        ;(if (back) h.redo else h.undo).add(e)
        when (e) {
            is Blocks -> {
                val target = edited[e.path] ?: return
                val values = if (back) e.before else e.after
                e.idx.forEachIndexed { n, i -> target[i] = values[n] }
                if (e.path == v.layout.blockdata) redraw(v, e.idx.toList())
            }
            is Border -> {
                borders[e.path]?.let { (if (back) e.before else e.after).copyInto(it) }
                revision++
            }
            is Objects -> {
                val list = if (back) e.before else e.after
                objectsByMap[e.map] = list
                objects = list
                selectedObj = (if (back) e.selBefore else e.selAfter).coerceIn(-1, list.size - 1)
                if (selectedObj >= 0) selectedEv = -1
                revision++
            }
            is Evs -> {
                val list = if (back) e.before else e.after
                eventsByMap[e.map] = list
                events = list
                selectedEv = (if (back) e.selBefore else e.selAfter).coerceIn(-1, list.size - 1)
                if (selectedEv >= 0) selectedObj = -1
                revision++
            }
            is HeaderEdit -> {
                val h = if (back) e.before else e.after
                headerByMap[e.map] = h
                header = h
            }
            is WildEdit -> {
                wildByMap[e.map] = if (back) e.before else e.after
                wildRev++
            }
            is ConnEdit -> {
                for ((n, l) in (if (back) e.before else e.after)) connsByMap[n] = l
                conns = connsByMap[v.name] ?: conns
                connSel = connSel.coerceIn(-1, conns.size - 1)
                connsDirty = true
            }
            else -> {
                applyData(e, back)
                open(v.name)
            }
        }
        refresh()
    }

    private fun u16(old: ByteArray, data: IntArray): ByteArray {
        val out = old.copyOf(maxOf(old.size, data.size * 2))
        data.forEachIndexed { i, b ->
            out[i * 2] = b.toByte()
            out[i * 2 + 1] = (b shr 8).toByte()
        }
        return out
    }

    /** Grava tudo que mudou: map.bin, border.bin, map.json (layout) e layouts.json (tilesets). */
    fun save() {
        endStroke()
        val f = files ?: return
        if (saving || !unsaved) return
        val blocks = saved.keys.mapNotNull { p -> edited[p]?.takeIf { !it.contentEquals(saved[p]) }?.let { p to it.copyOf() } }
        val edges = savedBorders.keys.mapNotNull { p -> borders[p]?.takeIf { !it.contentEquals(savedBorders[p]) }?.let { p to it.copyOf() } }
        val maps = savedLayout.keys.mapNotNull { m -> mapLayout[m]?.takeIf { it != savedLayout[m] }?.let { m to it } }
        val sets = savedTilesets.keys.mapNotNull { id -> tilesets[id]?.takeIf { it != savedTilesets[id] }?.let { id to it } }
        val objs = savedObjects.keys.mapNotNull { m -> objectsByMap[m]?.takeIf { it != savedObjects[m] }?.let { m to it } }
        val evs = savedEvents.keys.mapNotNull { m -> eventsByMap[m]?.takeIf { it != savedEvents[m] }?.let { m to it } }
        val evBefore = evs.associate { (m, _) -> m to savedEvents[m].orEmpty() }
        val evConsts = evs.associate { (m, _) -> m to mapConsts[m].orEmpty() }
        val heads = savedHeaders.keys.mapNotNull { m -> headerByMap[m]?.takeIf { it != savedHeaders[m] }?.let { m to it } }
        val headBefore = heads.associate { (m, _) -> m to savedHeaders[m]!! }
        val cons = savedConns.keys.mapNotNull { m -> connsByMap[m]?.takeIf { it != savedConns[m] }?.let { m to it } }
        val wilds = savedWild.keys.mapNotNull { m -> wildByMap[m]?.let { cfWild(it) }?.takeIf { it != savedWild[m] }?.let { m to it } }
        val wildFields = if (wildFieldsDirty) wildDoc?.fields else null
        val wildLv = wildDoc?.let { 5.coerceIn(it.minLevel, it.maxLevel) } ?: 5
        val wildConsts = wilds.associate { (m, _) -> m to mapConsts[m].orEmpty() }
        val healBase = healAll
        val healText0 = healText
        saving = true
        viewModelScope.launch {
            var text = "Salvo"
            var newHeal: List<GEvent>? = null
            var newHealText: String? = null
            try {
                withContext(Dispatchers.IO) {
                    fun read(p: String) = f.readBytes(p) ?: throw MapLoadException("Não consegui ler $p.")
                    for ((p, d) in blocks + edges) f.writeBytes(p, u16(read(p), d))
                    for ((m, id) in maps) {
                        val p = "data/maps/$m/map.json"
                        f.writeBytes(p, MapParsers.setJsonString(String(read(p)), "layout", id).toByteArray())
                    }
                    for ((m, list) in objs) {
                        val p = "data/maps/$m/map.json"
                        f.writeBytes(p, MapEvents.writeObjects(String(read(p)), list).toByteArray())
                    }
                    for ((m, list) in evs) {
                        val p = "data/maps/$m/map.json"
                        f.writeBytes(p, MapEventsMore.writeMapEvents(String(read(p)), evBefore[m].orEmpty(), list, evCfg).toByteArray())
                    }
                    for ((m, h) in heads) {
                        val p = "data/maps/$m/map.json"
                        f.writeBytes(p, MapHeaders.write(String(read(p)), headBefore[m]!!, h).toByteArray())
                    }
                    for ((m, list) in cons) {
                        val p = "data/maps/$m/map.json"
                        f.writeBytes(p, MapConns.write(String(read(p)), list).toByteArray())
                    }
                    if (wilds.isNotEmpty() || wildFields != null) {
                        val edits = LinkedHashMap<String, List<WildGroup>>()
                        for ((m, list) in wilds) {
                            val c = wildConsts[m].orEmpty()
                            if (c.isEmpty()) throw MapLoadException("Não sei a constante (MAP_...) de $m para gravar os wilds.")
                            edits[c] = list
                        }
                        f.writeBytes(WildData.PATH, WildData.apply(String(read(WildData.PATH)), edits, wildFields, wildLv).toByteArray())
                    }
                    val healEdits = LinkedHashMap<String, List<GEvent>>()
                    for ((m, list) in evs) {
                        val c = evConsts[m].orEmpty()
                        val mine = list.filter { it.type == EvType.HEAL }
                        if (c.isNotEmpty() && mine != MapEventsMore.healOf(healBase, c)) healEdits[c] = mine
                    }
                    if (healEdits.isNotEmpty() && !healBroken) {
                        val merged = MapEventsMore.mergeHeal(healBase, healEdits)
                        val txt = MapEventsMore.writeHeal(healText0, merged, evCfg)
                        f.writeBytes(healPath, txt.toByteArray())
                        newHeal = merged
                        newHealText = txt
                    }
                    if (sets.isNotEmpty()) {
                        val p = "data/layouts/layouts.json"
                        var json = String(read(p))
                        for ((id, t) in sets) {
                            json = MapParsers.setJsonString(json, "primary_tileset", t.first, id)
                            json = MapParsers.setJsonString(json, "secondary_tileset", t.second, id)
                        }
                        f.writeBytes(p, json.toByteArray())
                    }
                }
                saved.putAll(blocks)
                savedBorders.putAll(edges)
                savedLayout.putAll(maps)
                savedTilesets.putAll(sets)
                savedObjects.putAll(objs)
                savedEvents.putAll(evs)
                savedHeaders.putAll(heads)
                savedConns.putAll(cons)
                savedWild.putAll(wilds)
                if (wildFields != null) wildFieldsDirty = false
                newHeal?.let {
                    healAll = it
                    healText = newHealText
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                text = "Erro ao salvar: ${e.message}"
            }
            saving = false
            refresh()
            toast(text)
        }
    }

    var stamp by mutableStateOf<Stamp?>(null)

    // A aba Colisão muda o que as ferramentas editam, como no editor de PC (padrões: colisão 0, elevação 3)
    var tab by mutableStateOf(PanelTab.TILES)
    val collisionMode: Boolean get() = tab == PanelTab.COLLISION
    var collision by mutableIntStateOf(0)
    var elevation by mutableIntStateOf(3)
    var opacity by mutableFloatStateOf(0.5f)
    private val permission: Int get() = (collision shl 10) or (elevation shl 12)

    fun copyFromMap(x0: Int, y0: Int, x1: Int, y1: Int) {
        val v = view ?: return
        val x = minOf(x0, x1)
        val y = minOf(y0, y1)
        val w = abs(x1 - x0) + 1
        val h = abs(y1 - y0) + 1
        val values = IntArray(w * h) { v.blocks[(y + it / w) * v.layout.width + x + it % w] }
        stamp = Stamp(w, h, values, true)
        selectedMetatile = values[0] and 0x3FF
    }

    fun copyFromSheet(c0: Int, r0: Int, c1: Int, r1: Int) {
        val sheet = view?.sheet ?: return
        val c = minOf(c0, c1)
        val r = minOf(r0, r1)
        val w = abs(c1 - c0) + 1
        val h = abs(r1 - r0) + 1
        val values = IntArray(w * h) {
            val id = (r + it / w) * sheet.cols + c + it % w
            if (id < sheet.total) id else -1
        }
        stamp = Stamp(w, h, values, false, c, r)
        if (values[0] >= 0) selectedMetatile = values[0]
    }

    /** Desenho da seleção com os tilesets do mapa aberto (a prévia que segue o dedo). */
    fun stampImage(v: MapView, s: Stamp): ImageBitmap {
        val bmp = Bitmap.createBitmap(s.w * 16, s.h * 16, Bitmap.Config.ARGB_8888)
        s.values.forEachIndexed { i, value ->
            if (value >= 0) bmp.setPixels(v.renderer.metatile(value and 0x3FF), 0, 16, i % s.w * 16, i / s.w * 16, 16, 16)
        }
        return bmp.asImageBitmap()
    }

    // ───────────────────────── Prefabs ─────────────────────────
    // Guardados em prefabs.json (mesmo arquivo e formato do Porymap / editor de PC) e gravados na hora,
    // como no PC. Só aparecem os que servem aos tilesets do mapa aberto.

    var prefabs by mutableStateOf<List<Prefab>>(emptyList()); private set

    /** Não vazio = o prefabs.json existe mas não deu para ler; nada é gravado nele até corrigir. */
    var prefabsError by mutableStateOf(""); private set

    /** Esperando o usuário marcar uma área no mapa (ferramenta Seleção) para criar/refazer um prefab. */
    var awaitingArea by mutableStateOf<AreaRequest?>(null); private set

    /** Diálogo de criar/editar aberto. */
    var draft by mutableStateOf<PrefabDraft?>(null); private set

    var activePrefab by mutableStateOf<String?>(null); private set
    private var activeStamp: Stamp? = null
    private val prefabLock = Mutex()

    private suspend fun loadPrefabs(f: SafFiles) {
        var list = emptyList<Prefab>()
        var err = ""
        try {
            list = withContext(Dispatchers.IO) { f.readText(cfg.prefabsPath)?.let { PrefabCodec.parse(it) } ?: emptyList() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            err = "Não consegui ler ${cfg.prefabsPath}: ${e.message}. Corrija o arquivo; até lá nada é gravado nele."
        }
        prefabs = list
        prefabsError = err
    }

    private fun canEditPrefabs(): Boolean {
        if (prefabsError.isEmpty()) return true
        toast(prefabsError)
        return false
    }

    /** Grava o prefabs.json com a lista de agora (as gravações saem na ordem em que foram pedidas). */
    private fun persistPrefabs(okMessage: String? = null) {
        val f = files ?: return
        val text = PrefabCodec.toJson(prefabs)
        val path = cfg.prefabsPath
        viewModelScope.launch {
            try {
                prefabLock.withLock {
                    withContext(Dispatchers.IO) { f.writeBytes(path, text.toByteArray(Charsets.UTF_8)) }
                }
                if (okMessage != null) toast(okMessage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Erro ao gravar $path: ${e.message}")
            }
        }
    }

    fun isActivePrefab(p: Prefab): Boolean = activePrefab == p.id && stamp != null && stamp === activeStamp

    /** Escolhe o prefab como "carimbo": é colado do mesmo jeito que uma seleção copiada do mapa. */
    fun usePrefab(p: Prefab) {
        awaitingArea = null
        val s = Stamp(p.width, p.height, p.cells.copyOf(), true)
        activeStamp = s
        activePrefab = p.id
        stamp = s
        tool = MapTool.SELECT
    }

    /** Botão "Novo": já com o nome, falta marcar a área no mapa com a Seleção. */
    fun startNewPrefab(name: String) {
        if (!canEditPrefabs()) return
        awaitingArea = AreaRequest(null, name.trim())
        stamp = null
        tool = MapTool.SELECT
    }

    fun cancelAreaRequest() {
        awaitingArea = null
    }

    /**
     * Fim de uma seleção feita no mapa. Se há um prefab esperando área, abre o diálogo dele;
     * senão é a cópia normal da ferramenta Seleção.
     */
    fun selectArea(x0: Int, y0: Int, x1: Int, y1: Int) {
        val req = awaitingArea
        val v = view
        if (req == null || v == null) {
            copyFromMap(x0, y0, x1, y1)
            return
        }
        val x = minOf(x0, x1)
        val y = minOf(y0, y1)
        val w = abs(x1 - x0) + 1
        val h = abs(y1 - y0) + 1
        val cells = IntArray(w * h) { v.blocks[(y + it / w) * v.layout.width + x + it % w] }
        awaitingArea = null
        stamp = null
        draft = PrefabDraft(req.id, req.name, w, h, cells, v.layout.primary, v.layout.secondary)
    }

    fun editPrefab(p: Prefab) {
        if (!canEditPrefabs()) return
        draft = PrefabDraft(p.id, p.name, p.width, p.height, p.cells.copyOf(), p.primary, p.secondary)
    }

    fun closeDraft() {
        draft = null
    }

    /** "Nova área" no diálogo de um prefab existente: marca outra área no mapa e troca o conteúdo. */
    fun replacePrefabArea(d: PrefabDraft, name: String) {
        awaitingArea = AreaRequest(d.id, name.trim().ifEmpty { d.name })
        draft = null
        stamp = null
        tool = MapTool.SELECT
    }

    /** off: posições que o usuário desligou no diálogo. Tira as bordas vazias e grava. */
    fun savePrefab(d: PrefabDraft, name: String, off: Set<Int>) {
        val v = view ?: return
        if (!canEditPrefabs()) return
        val cells = IntArray(d.cells.size) { if (it in off) -1 else d.cells[it] }
        val t = PrefabCodec.trim(d.w, d.h, cells)
        if (t == null) {
            toast("Deixe pelo menos um bloco no prefab.")
            return
        }
        val (pri, sec) = PrefabCodec.usedTilesets(
            t.cells, cfg.primaryMetatiles, v.sheet.total,
            d.primary.ifEmpty { v.layout.primary }, d.secondary.ifEmpty { v.layout.secondary },
        )
        val p = Prefab(d.id ?: PrefabCodec.newId(), name.trim(), t.w, t.h, pri, sec, t.cells)
        val exists = d.id != null && prefabs.any { it.id == d.id }
        prefabs = if (exists) prefabs.map { if (it.id == d.id) p else it } else prefabs + p
        if (activePrefab == p.id) {
            stamp = null
            activePrefab = null
        }
        draft = null
        persistPrefabs(if (exists) "Prefab “${p.name}” salvo." else "Prefab “${p.name}” criado.")
    }

    fun duplicatePrefab(id: String) {
        if (!canEditPrefabs()) return
        val i = prefabs.indexOfFirst { it.id == id }
        if (i < 0) return
        val src = prefabs[i]
        val copy = src.copy(id = PrefabCodec.newId(), name = src.name + " (cópia)")
        prefabs = prefabs.take(i + 1) + copy + prefabs.drop(i + 1)
        draft = null
        persistPrefabs("Prefab duplicado.")
    }

    fun deletePrefab(id: String) {
        if (!canEditPrefabs()) return
        prefabs = prefabs.filter { it.id != id }
        if (activePrefab == id) {
            stamp = null
            activePrefab = null
        }
        draft = null
        persistPrefabs("Prefab excluído.")
    }

    /** Acrescenta os prefabs padrão do jogo do projeto (Emerald, FireRed ou Ruby) que ainda não estão na lista. */
    fun importDefaultPrefabs() {
        if (!canEditPrefabs()) return
        val name = when (cfg.version) {
            "pokefirered" -> "firered"
            "pokeruby" -> "ruby"
            else -> "emerald"
        }
        viewModelScope.launch {
            try {
                val defaults = withContext(Dispatchers.IO) {
                    PrefabCodec.parse(
                        getApplication<Application>().assets.open("prefabs/default_$name.json").use { it.readBytes().toString(Charsets.UTF_8) }
                    )
                }
                val have = prefabs.map { PrefabCodec.key(it) }.toSet()
                val missing = defaults.filter { PrefabCodec.key(it) !in have }
                if (missing.isEmpty()) {
                    toast("Os prefabs padrão já estão no projeto.")
                } else {
                    prefabs = prefabs + missing
                    persistPrefabs("${missing.size} prefabs padrão adicionados.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Não deu para importar os padrões: ${e.message}")
            }
        }
    }

    /** Desenho do rascunho com os tilesets do mapa aberto; off = blocos desligados (ficam transparentes). */
    fun draftImage(v: MapView, d: PrefabDraft, off: Set<Int>): ImageBitmap {
        val bmp = Bitmap.createBitmap(d.w * 16, d.h * 16, Bitmap.Config.ARGB_8888)
        d.cells.forEachIndexed { i, value ->
            if (value >= 0 && i !in off) bmp.setPixels(v.renderer.metatile(value and 0x3FF), 0, 16, i % d.w * 16, i / d.w * 16, 16, 16)
        }
        return bmp.asImageBitmap()
    }

    /** Cola a seleção com o canto superior esquerdo em (x,y). Conta como um passo do desfazer. */
    fun paste(x: Int, y: Int) {
        val v = view ?: return
        val s = stamp ?: return
        if (mapBusy) return
        endStroke()
        val changed = ArrayList<Int>()
        s.values.forEachIndexed { n, value ->
            val tx = x + n % s.w
            val ty = y + n / s.w
            if (value < 0 || (value and 0x3FF) >= v.sheet.total) return@forEachIndexed
            if (tx !in 0 until v.layout.width || ty !in 0 until v.layout.height) return@forEachIndexed
            val i = ty * v.layout.width + tx
            val new = if (s.fromMap) value else (v.blocks[i] and 0xFC00) or value
            if (v.blocks[i] == new) return@forEachIndexed
            saved.getOrPut(v.layout.blockdata) { v.blocks.copyOf() }
            track(v.layout.blockdata, i, v.blocks[i])
            v.blocks[i] = new
            changed.add(i)
        }
        redraw(v, changed)
        endStroke()
    }

    fun load(uri: Uri) {
        if (loadedUri == uri) return
        loadedUri = uri
        edited.clear()
        stamp = null
        histories.clear()
        mapLayout.clear()
        tilesets.clear()
        borders.clear()
        savedLayout.clear()
        savedTilesets.clear()
        savedBorders.clear()
        saved.clear()
        pending.clear()
        objectsByMap.clear()
        savedObjects.clear()
        eventsByMap.clear()
        savedEvents.clear()
        headerByMap.clear()
        savedHeaders.clear()
        connsByMap.clear()
        savedConns.clear()
        wildDoc = null
        wildError = ""
        wildLoading = false
        wildTried = false
        wildByMap.clear()
        savedWild.clear()
        wildFieldsDirty = false
        wildFocus = null
        wildRev++
        conns = emptyList()
        connSel = -1
        connsDirty = false
        header = null
        headerLists = null
        mapConsts.clear()
        events = emptyList()
        selectedEv = -1
        eventLists = null
        healAll = emptyList()
        healText = null
        healBroken = false
        openConst = ""
        sprites.clear()
        spriteAsked.clear()
        objects = emptyList()
        selectedObj = -1
        catalog = null
        objKey = ""
        prefabs = emptyList()
        prefabsError = ""
        awaitingArea = null
        draft = null
        activePrefab = null
        activeStamp = null
        refresh()
        view = null
        selected = ""
        val f = SafFiles(getApplication<Application>().contentResolver, uri)
        files = f
        busy = true
        message = ""
        viewModelScope.launch {
            try {
                val data = withContext(Dispatchers.IO) {
                    val rawCfg = f.readText("porymap.project.cfg")
                    cfgRaw = rawCfg
                    val c = ProjectCfg.parse(rawCfg)
                    val g = MapParsers.mapGroups(
                        f.readText("data/maps/map_groups.json") ?: throw MapLoadException("Não achei data/maps/map_groups.json.")
                    )
                    val l = MapParsers.layouts(
                        f.readText("data/layouts/layouts.json") ?: throw MapLoadException("Não achei data/layouts/layouts.json.")
                    )
                    Triple(c, g, l)
                }
                cfg = data.first
                gameVersion = cfg.version
                layouts = data.third
                loader = TilesetLoader(f, cfg)
                groups = data.second
                layoutIds = data.third.keys.toList()
                tilesetNames = withContext(Dispatchers.IO) { TilesetLoader(f, cfg).names() }
                expanded = data.second.take(1).map { it.label }.toSet()
                val ev = withContext(Dispatchers.IO) {
                    runCatching { EventCatalog.load(f) }.getOrNull() to f.readText("porymap.project.cfg").orEmpty()
                }
                catalog = ev.first
                applyEventCfg(ev.second)
                val more = withContext(Dispatchers.IO) {
                    runCatching { EventLists.load(f) }.getOrNull() to f.readText(healPath)
                }
                eventLists = more.first
                headerLists = withContext(Dispatchers.IO) { runCatching { HeaderLists.load(f) }.getOrNull() }
                healText = more.second
                try {
                    healAll = MapEventsMore.parseHeal(more.second, evCfg)
                } catch (e: Exception) {
                    healBroken = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: e.javaClass.simpleName
            }
            loadPrefabs(f)
            busy = false
        }
    }

    fun toggleGroup(label: String) {
        expanded = if (label in expanded) expanded - label else expanded + label
    }

    fun open(name: String, selectWarp: Int = -1) {
        selected = name
        job?.cancel()
        mapBusy = true
        message = ""
        job = viewModelScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) { Triple(build(name), objectsOf(name), eventsOf(name)) }
                val hdr = withContext(Dispatchers.IO) { runCatching { headerOf(name) }.getOrNull() }
                val cs = withContext(Dispatchers.IO) { runCatching { connsOf(name) }.getOrDefault(emptyList()) }
                view = loaded.first
                header = hdr
                conns = cs
                connSel = -1
                objects = loaded.second
                events = loaded.third
                openConst = mapConsts[name].orEmpty()
                selectedObj = -1
                selectedEv = warpIndex(loaded.third, selectWarp)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                view = null
                header = null
                objects = emptyList()
                events = emptyList()
                selectedEv = -1
                message = e.message ?: e.javaClass.simpleName
            }
            mapBusy = false
            refresh()
        }
    }

    private fun mapJson(name: String): Map<String, Any?> {
        val f = files ?: throw MapLoadException("Projeto não carregado.")
        val text = f.readText("data/maps/$name/map.json") ?: throw MapLoadException("Não achei data/maps/$name/map.json.")
        return MiniJson.parse(text).asObj() ?: throw MapLoadException("data/maps/$name/map.json inválido.")
    }

    private fun layoutOf(name: String, json: Map<String, Any?>): LayoutInfo {
        val id = mapLayout[name] ?: json["layout"] as? String ?: throw MapLoadException("O map.json de $name não tem \"layout\".")
        var layout = layouts[id] ?: throw MapLoadException("O layout $id não está em layouts.json.")
        tilesets[id]?.let { (p, s) ->
            layout = LayoutInfo(layout.id, layout.name, layout.width, layout.height, p, s, layout.border, layout.blockdata)
        }
        if (layout.width <= 0 || layout.height <= 0) throw MapLoadException("O layout $id tem tamanho inválido.")
        return layout
    }

    private fun sessionOf(layout: LayoutInfo): Session {
        val ld = loader ?: throw MapLoadException("Projeto não carregado.")
        return synchronized(sessions) {
            sessions.getOrPut(layout.primary + "|" + layout.secondary) {
                val r = MapRenderer(cfg, ld.load(layout.primary, false), ld.load(layout.secondary, true))
                val sh = r.renderSheet()
                Session(r, MetatileSheet(bitmap(sh.pixels, sh.wPx, sh.hPx), sh.cols, sh.total, cfg.primaryMetatiles))
            }
        }
    }

    private fun blocksOf(l: LayoutInfo) =
        edited[l.blockdata] ?: MapParsers.blocks(files?.readBytes(l.blockdata), l.width * l.height)

    private fun build(name: String): MapView {
        val json = mapJson(name)
        val layout = layoutOf(name, json)
        val session = sessionOf(layout)
        val blocks = blocksOf(layout)
        val chunks = session.renderer.renderMap(layout.width, layout.height, blocks).map {
            val bmp = Bitmap.createBitmap(it.wPx, it.hPx, Bitmap.Config.ARGB_8888)
            bmp.setPixels(it.pixels, 0, it.wPx, 0, 0, it.wPx, it.hPx)
            MapChunk(it.bx, it.by, it.wPx, it.hPx, bmp)
        }

        // MAP_PETALBURG_CITY -> PetalburgCity (compara só letras e números)
        fun key(s: String) = s.uppercase().filter { it.isLetterOrDigit() }
        val names = groups.flatMap { it.maps }.associateBy { key(it) }
        val strips = (connsByMap[name] ?: MapParsers.connections(json)).mapNotNull { c ->
            try {
                val other = names[key(c.mapId.removePrefix("MAP_"))] ?: return@mapNotNull null
                val l = layoutOf(other, mapJson(other))
                val spec = MapParsers.strip(c, layout.width, layout.height, l.width, l.height) ?: return@mapNotNull null
                val px = sessionOf(l).renderer.renderCrop(blocksOf(l), l.width, spec)
                ConnStrip(other, spec, bitmap(px, spec.w * 16, spec.h * 16))
            } catch (e: Exception) {
                null // uma conexão com problema não impede de abrir o mapa
            }
        }
        return MapView(name, layout, chunks, session.sheet, strips, blocks, session.renderer,
            borders[layout.border] ?: MapParsers.blocks(files?.readBytes(layout.border), 4))
    }

    /** Pincel: pinta a linha de blocos entre dois pontos (para o arraste não deixar buracos). */
    fun paint(x0: Int, y0: Int, x1: Int, y1: Int) {
        val v = view ?: return
        val id = selectedMetatile
        val paintCollision = collisionMode
        if (mapBusy || (!paintCollision && id >= v.sheet.total)) return
        val steps = maxOf(abs(x1 - x0), abs(y1 - y0), 1)
        val changed = ArrayList<Int>()
        for (s in 0..steps) {
            val x = x0 + (x1 - x0) * s / steps
            val y = y0 + (y1 - y0) * s / steps
            if (x !in 0 until v.layout.width || y !in 0 until v.layout.height) continue
            val i = y * v.layout.width + x
            val new = if (paintCollision) (v.blocks[i] and 0x3FF) or permission else (v.blocks[i] and 0xFC00) or id
            if (v.blocks[i] == new) continue
            saved.getOrPut(v.layout.blockdata) { v.blocks.copyOf() }
            track(v.layout.blockdata, i, v.blocks[i])
            v.blocks[i] = new
            changed.add(i)
        }
        redraw(v, changed)
    }

    fun fill(x: Int, y: Int) {
        val v = view ?: return
        val id = selectedMetatile
        if (mapBusy || (!collisionMode && id >= v.sheet.total) || x !in 0 until v.layout.width || y !in 0 until v.layout.height) return
        endStroke()
        val old = v.blocks.copyOf()
        val changed = MapParsers.floodFill(
            v.blocks, v.layout.width, v.layout.height, x, y,
            if (collisionMode) permission else id,
            if (collisionMode) 0xFC00 else 0x3FF,
        )
        if (changed.isEmpty()) return
        saved.getOrPut(v.layout.blockdata) { old }
        for (i in changed) track(v.layout.blockdata, i, old[i])
        redraw(v, changed)
        endStroke()
    }

    fun pick(x: Int, y: Int) {
        val v = view ?: return
        if (x !in 0 until v.layout.width || y !in 0 until v.layout.height) return
        val block = v.blocks[y * v.layout.width + x]
        if (collisionMode) {
            collision = (block shr 10) and 3
            elevation = (block shr 12) and 15
        } else {
            selectedMetatile = block and 0x3FF
        }
    }

    private fun redraw(v: MapView, changed: List<Int>) {
        if (changed.isEmpty()) return
        edited[v.layout.blockdata] = v.blocks
        for (i in changed) {
            val x = i % v.layout.width
            val y = i / v.layout.width
            val c = v.chunks.first { x >= it.bx && x < it.bx + it.wPx / 16 && y >= it.by && y < it.by + it.hPx / 16 }
            c.bitmap.setPixels(v.renderer.metatile(v.blocks[i] and 0x3FF), 0, 16, (x - c.bx) * 16, (y - c.by) * 16, 16, 16)
        }
        revision++
    }

    // ───────────────────────── Menu File ─────────────────────────

    enum class FileOp { NEW_MAP, NEW_LAYOUT, NEW_TILESET, DUP_MAP, DUP_LAYOUT }

    /** Janela do menu (botão hambúrguer) aberta. */
    var menuOpen by mutableStateOf(false)

    /** Formulário aberto (Novo mapa, Duplicar...), ou null. */
    var fileOp by mutableStateOf<FileOp?>(null); private set
    var fileBusy by mutableStateOf(false); private set
    var fileError by mutableStateOf(""); private set

    fun openFileOp(op: FileOp) {
        endStroke()
        fileError = ""
        menuOpen = false
        fileOp = op
    }

    fun closeFileOp() {
        if (!fileBusy) fileOp = null
    }

    /** Grupo do mapa aberto (o padrão ao duplicar). */
    val openGroup: String get() = groups.firstOrNull { g -> view?.name?.let { it in g.maps } == true }?.label ?: groups.firstOrNull()?.label.orEmpty()

    /** Tilesets do mapa aberto, ou os primeiros da lista (padrão de um layout novo). */
    fun defaultTilesets(): Pair<String, String> {
        val l = view?.layout
        return (l?.primary?.takeIf { it.isNotEmpty() } ?: tilesetNames.first.firstOrNull().orEmpty()) to
            (l?.secondary?.takeIf { it.isNotEmpty() } ?: tilesetNames.second.firstOrNull().orEmpty())
    }

    /** Valores padrão do cabeçalho de um mapa novo (preferindo os neutros, senão o primeiro de cada lista do projeto). */
    fun defaultHeader(): NewHeader {
        val l = headerLists
        fun pick(list: List<String>?, vararg prefer: String, fallback: String) =
            prefer.firstOrNull { list?.contains(it) == true } ?: list?.firstOrNull() ?: fallback
        return NewHeader(
            pick(l?.songs, "MUS_DUMMY", fallback = "MUS_DUMMY"),
            pick(l?.sections, "MAPSEC_NONE", fallback = "MAPSEC_NONE"),
            pick(l?.weather, "WEATHER_SUNNY", "WEATHER_NONE", fallback = "WEATHER_NONE"),
            pick(l?.types, "MAP_TYPE_TOWN", fallback = "MAP_TYPE_TOWN"),
            pick(l?.battleScenes, "MAP_BATTLE_SCENE_NORMAL", fallback = "MAP_BATTLE_SCENE_NORMAL"),
        )
    }

    /** Lê de novo map_groups.json, layouts.json e a lista de tilesets (depois de criar algo no projeto). */
    private suspend fun reloadIndex(f: SafFiles) {
        val r = withContext(Dispatchers.IO) {
            val g = MapParsers.mapGroups(f.readText(ProjectOps.GROUPS) ?: throw MapLoadException("Não achei ${ProjectOps.GROUPS}."))
            val l = MapParsers.layouts(f.readText(ProjectOps.LAYOUTS) ?: throw MapLoadException("Não achei ${ProjectOps.LAYOUTS}."))
            val ld = TilesetLoader(f, cfg) // novo: o antigo guarda o headers.h de antes
            Triple(g, l, ld to ld.names())
        }
        groups = r.first
        layouts = r.second
        layoutIds = r.second.keys.toList()
        loader = r.third.first
        tilesetNames = r.third.second
    }

    /** Roda [work] fora da tela, recarrega o índice do projeto e, se devolver o nome de um mapa, abre ele. */
    private fun fileTask(done: String, work: (SafFiles) -> String?) {
        val f = files ?: return
        if (fileBusy) return
        fileBusy = true
        fileError = ""
        viewModelScope.launch {
            try {
                val openAfter = withContext(Dispatchers.IO) { work(f) }
                reloadIndex(f)
                fileOp = null
                toast(done)
                if (openAfter != null) {
                    expanded = expanded + groups.filter { openAfter in it.maps }.map { it.label }
                    open(openAfter)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fileError = e.message ?: e.javaClass.simpleName
            }
            fileBusy = false
        }
    }

    /** Mapa novo. [newLayout] cria um layout junto; senão usa o [layoutId] que já existe. */
    fun createMap(name: String, group: String, header: NewHeader, newLayout: LayoutForm?, layoutId: String?) {
        val raw = cfgRaw
        val c = cfg
        val gs = groups
        val ls = layouts
        fileTask("Mapa $name criado.") { f ->
            val spec = newLayout?.let {
                NewLayoutSpec(name + "_Layout", ProjectOps.layoutId(name), it.w, it.h, it.primary, it.secondary, name)
            }
            ProjectOps.createMap(f, gs, ls, name, group, header, spec, layoutId, c, raw)
            name
        }
    }

    fun createLayout(name: String, id: String, w: Int, h: Int, primary: String, secondary: String) {
        val raw = cfgRaw
        val c = cfg
        val ls = layouts
        fileTask("Layout $name criado.") { f ->
            ProjectOps.createLayout(f, ls, NewLayoutSpec(name, id, w, h, primary, secondary), c, raw)
            null
        }
    }

    fun createTileset(name: String, secondary: Boolean, checkerboard: Boolean) {
        val c = cfg
        val existing = tilesetNames.first + tilesetNames.second
        fileTask("Tileset $name criado.") { f ->
            ProjectOps.createTileset(f, existing, name, secondary, c, checkerboard)
            null
        }
    }

    /** A cópia sai do map.json gravado (cabeçalho, conexões e eventos), então o mapa aberto precisa estar salvo. */
    val canDuplicateMap: Boolean get() = view != null && !unsaved

    fun duplicateMap(name: String, group: String, withLayout: Boolean) {
        val v = view ?: return
        val raw = cfgRaw
        val c = cfg
        val gs = groups
        val ls = layouts
        val src = v.name
        val srcLayout = v.layout
        val blocks = if (withLayout) ProjectOps.u16(v.blocks) else null
        val border = if (withLayout) ProjectOps.u16(v.border) else null
        fileTask("Mapa $name criado.") { f ->
            ProjectOps.duplicateMap(f, gs, ls, src, name, group, withLayout, srcLayout, blocks, border, c, raw)
            name
        }
    }

    /** Duplica o layout do mapa aberto, já com as edições ainda não salvas. */
    fun duplicateLayout(name: String, id: String) {
        val v = view ?: return
        val raw = cfgRaw
        val c = cfg
        val ls = layouts
        val src = v.layout
        val blocks = ProjectOps.u16(v.blocks)
        val border = ProjectOps.u16(v.border)
        fileTask("Layout $name criado.") { f ->
            ProjectOps.duplicateLayout(f, ls, src, name, id, blocks, border, c, raw)
            null
        }
    }

    // ───────────── Exportar imagem do mapa ─────────────

    /**
     * Desenho do mapa aberto (com as edições). Com [stitched], os mapas ligados por conexões
     * (cima, baixo, esquerda, direita) aparecem inteiros ao redor, nas posições das conexões.
     */
    private fun renderImage(stitched: Boolean): Bitmap {
        val v = view ?: throw MapLoadException("Abra um mapa primeiro.")
        class Piece(val draw: (Canvas, Int, Int) -> Unit)
        val pieces = ArrayList<Piece>()
        for (c in v.chunks) {
            pieces.add(Piece { cv, ox, oy -> cv.drawBitmap(c.bitmap, (ox + c.bx * 16).toFloat(), (oy + c.by * 16).toFloat(), null) })
        }
        val mw = v.layout.width * 16
        val mh = v.layout.height * 16
        var minX = 0
        var minY = 0
        var maxX = mw
        var maxY = mh
        if (stitched) {
            fun key(s: String) = s.uppercase().filter { it.isLetterOrDigit() }
            val names = groups.flatMap { it.maps }.associateBy { key(it) }
            val list = connsByMap[v.name] ?: MapParsers.connections(mapJson(v.name))
            for (c in list) {
                val dir = c.direction.lowercase()
                if (dir !in setOf("up", "down", "left", "right")) continue
                val other = names[key(c.mapId.removePrefix("MAP_"))] ?: continue
                val l = try { layoutOf(other, mapJson(other)) } catch (e: Exception) { continue }
                val pw = l.width * 16
                val ph = l.height * 16
                val nx = when (dir) { "left" -> -pw; "right" -> mw; else -> c.offset * 16 }
                val ny = when (dir) { "up" -> -ph; "down" -> mh; else -> c.offset * 16 }
                val chunks = sessionOf(l).renderer.renderMap(l.width, l.height, blocksOf(l))
                for (ch in chunks) {
                    pieces.add(Piece { cv, sx, sy ->
                        cv.drawBitmap(ch.pixels, 0, ch.wPx, nx + ch.bx * 16 + sx, ny + ch.by * 16 + sy, ch.wPx, ch.hPx, true, null)
                    })
                }
                minX = minOf(minX, nx); minY = minOf(minY, ny)
                maxX = maxOf(maxX, nx + pw); maxY = maxOf(maxY, ny + ph)
            }
        }
        val w = maxX - minX
        val h = maxY - minY
        if (w.toLong() * h > 48_000_000L) throw MapLoadException("A imagem seria grande demais (${w}×${h}).")
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        for (p in pieces) p.draw(cv, -minX, -minY)
        return bmp
    }

    /** Nome sugerido do arquivo de imagem. */
    fun exportName(stitched: Boolean) = (view?.name ?: "map") + (if (stitched) "_stitched" else "") + ".png"

    fun exportImage(out: Uri, stitched: Boolean) {
        if (view == null) return
        endStroke()
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val bmp = renderImage(stitched)
                    try {
                        val st = getApplication<Application>().contentResolver.openOutputStream(out, "wt")
                            ?: throw MapLoadException("Não consegui gravar a imagem.")
                        st.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    } finally {
                        bmp.recycle()
                    }
                }
                toast("Imagem salva.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Erro ao exportar: ${e.message}")
            }
        }
    }

    // ───────────────────────── Editor de tileset (só visualização) ─────────────────────────

    var tsOpen by mutableStateOf(false); private set
    var tsData by mutableStateOf<TilesetEditorData?>(null); private set
    var tsError by mutableStateOf(""); private set

    /** Abre o Tileset Editor com os tilesets (primário e secundário) do mapa aberto. */
    fun openTilesetEditor() {
        val v = view
        val f = files
        val ld = loader
        menuOpen = false
        if (v == null || f == null || ld == null) {
            toast("Abra um mapa primeiro.")
            return
        }
        endStroke()
        tsOpen = true
        tsData = null
        tsError = ""
        val raw = cfgRaw
        val c = cfg
        val p = v.layout.primary
        val s = v.layout.secondary
        viewModelScope.launch {
            try {
                tsData = withContext(Dispatchers.IO) { TilesetEditorData.load(f, c, raw, ld, p, s) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                tsError = e.message ?: e.javaClass.simpleName
            }
        }
    }

    var tsSaving by mutableStateOf(false); private set

    /** Grava o tileset editado (metatiles, atributos e rótulos) e redesenha o mapa aberto com ele. */
    fun saveTilesetEditor(onDone: () -> Unit = {}) {
        val d = tsData ?: return
        val f = files ?: return
        val ld = loader ?: return
        if (tsSaving) return
        tsSaving = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { d.save(f, ld) }
                synchronized(sessions) { sessions.clear() }
                loader = TilesetLoader(f, cfg)
                if (view != null && selected.isNotEmpty()) open(selected)
                toast("Tileset salvo.")
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Erro ao salvar: ${e.message}")
            }
            tsSaving = false
        }
    }

    /** Importa um PNG indexado como imagem de tiles do tileset primário/secundário (só grava ao Salvar). */
    fun importTilesetTiles(sec: Boolean, uri: Uri, onDone: () -> Unit) {
        val d = tsData ?: return
        viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }
                val img = bytes?.let { decodeIndexedPng(it) }
                if (img == null) {
                    toast("A imagem precisa ser um PNG indexado (com paleta) e sem entrelaçamento.")
                    return@launch
                }
                val err = d.importTiles(sec, img)
                if (err != null) toast(err) else { toast("Tiles importados. Salve para gravar no projeto."); onDone() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Erro ao importar: ${e.message}")
            }
        }
    }

    /** Exporta os tiles do tileset como PNG indexado de 4 bits, com a paleta [pal]. */
    fun exportTilesetTiles(sec: Boolean, pal: Int, out: Uri) {
        val d = tsData ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val bytes = d.exportTilesPng(sec, pal)
                    val st = getApplication<Application>().contentResolver.openOutputStream(out, "wt")
                        ?: throw MapLoadException("Não consegui gravar a imagem.")
                    st.use { it.write(bytes) }
                }
                toast("Tiles exportados.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Erro ao exportar: ${e.message}")
            }
        }
    }

    /** Importa um .pal JASC de 16 cores na paleta [pal] (só grava ao Salvar). */
    fun importTilesetPalette(pal: Int, uri: Uri, onDone: () -> Unit) {
        val d = tsData ?: return
        viewModelScope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { String(it.readBytes()) }
                }
                val colors = text?.let { com.sapolindu.emeraldeditor.ow.parseJasc(it.removePrefix("\uFEFF")) }
                if (colors == null || colors.size != 16) {
                    toast("Use um .pal JASC com 16 cores.")
                    return@launch
                }
                d.setPalette(pal, colors)
                toast("Paleta importada. Salve para gravar no projeto.")
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Erro ao importar: ${e.message}")
            }
        }
    }

    fun exportTilesetPalette(pal: Int, out: Uri) {
        val d = tsData ?: return
        val bytes = d.exportPalette(pal).toByteArray()
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val st = getApplication<Application>().contentResolver.openOutputStream(out, "wt")
                        ?: throw MapLoadException("Não consegui gravar a paleta.")
                    st.use { it.write(bytes) }
                }
                toast("Paleta exportada.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Erro ao exportar: ${e.message}")
            }
        }
    }

    fun closeTilesetEditor() {
        tsOpen = false
        tsData = null
    }

    // ───────────────────────── Editor de scripts do mapa ─────────────────────────
    // Mostra e edita o data/maps/<Mapa>/scripts.pory inteiro (o do PC mostra só um evento). O texto
    // editado fica aqui (e não na tela) para sobreviver à troca de orientação da activity.

    var scriptsOpen by mutableStateOf(false); private set
    var scriptsLoading by mutableStateOf(false); private set
    var scriptsError by mutableStateOf(""); private set
    var scriptsInfo by mutableStateOf(""); private set
    var scriptsPath by mutableStateOf(""); private set
    var scriptsField by mutableStateOf(TextFieldValue("")); private set
    private var scriptsOriginal = ""
    private var scriptsCrlf = false

    val scriptsDirty: Boolean get() = scriptsOpen && scriptsError.isEmpty() && !scriptsLoading && scriptsField.text != scriptsOriginal

    fun onScriptsEdit(v: TextFieldValue) { scriptsField = v }

    fun openMapScripts() {
        val v = view
        val f = files
        menuOpen = false
        if (v == null || f == null) {
            toast("Abra um mapa primeiro.")
            return
        }
        endStroke()
        val path = "data/maps/${v.name}/scripts.pory"
        scriptsOpen = true
        scriptsLoading = true
        scriptsError = ""
        scriptsInfo = ""
        scriptsPath = path
        scriptsField = TextFieldValue("")
        scriptsOriginal = ""
        viewModelScope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { f.readText(path) }
                if (raw == null) {
                    scriptsError = "Este mapa não tem $path."
                } else {
                    scriptsCrlf = raw.contains("\r\n")
                    scriptsOriginal = raw.replace("\r\n", "\n")
                    scriptsField = TextFieldValue(scriptsOriginal)
                    scriptsInfo = "${v.name}  -  ${scriptsOriginal.count { it == '\n' } + 1} linhas"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                scriptsError = "Erro ao ler $path: ${e.message}"
            } finally {
                scriptsLoading = false
            }
        }
    }

    fun closeMapScripts() {
        scriptsOpen = false
        scriptsField = TextFieldValue("")
        scriptsOriginal = ""
        scriptsError = ""
        scriptsInfo = ""
    }

    /** Grava o scripts.pory (guarda o conteúdo anterior em scripts.pory.bak). O .inc NÃO é regenerado. */
    fun saveMapScripts(onDone: () -> Unit = {}) {
        val f = files ?: return
        if (!scriptsDirty) { onDone(); return }
        val path = scriptsPath
        val text = scriptsField.text
        val crlf = scriptsCrlf
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val old = f.readBytes(path)
                    if (old != null) f.writeBytes("$path.bak", old)
                    f.writeBytes(path, (if (crlf) text.replace("\n", "\r\n") else text).toByteArray(Charsets.UTF_8))
                }
                scriptsOriginal = text
                scriptsInfo = "Salvo em scripts.pory (backup: scripts.pory.bak). O .inc não foi atualizado."
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                scriptsInfo = "Erro ao salvar: ${e.message}"
                toast("Erro ao salvar o script: ${e.message}")
            }
        }
    }

    private fun bitmap(px: IntArray, w: Int, h: Int): ImageBitmap =
        Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
}
