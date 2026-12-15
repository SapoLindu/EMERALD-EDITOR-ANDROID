package com.sapolindu.emeraldeditor.map

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Ícones de Pokémon do projeto (graphics/pokemon/<espécie>/icon.png), com cache.
 * SPECIES_VULPIX_ALOLA -> graphics/pokemon/vulpix/alola/icon.png (ou o ícone da forma base), como no resto do app.
 */
class WildIcons(val owner: SafFiles) {
    private val cache = ConcurrentHashMap<String, ImageBitmap>()
    private val missing = ConcurrentHashMap.newKeySet<String>()
    private val gate = Semaphore(3)

    suspend fun icon(species: String): ImageBitmap? {
        cache[species]?.let { return it }
        if (species == "SPECIES_NONE" || species in missing) return null
        return gate.withPermit {
            withContext(Dispatchers.IO) {
                val found = runCatching {
                    val words = species.removePrefix("SPECIES_").lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
                    var dir = "graphics/pokemon"
                    var best: String? = null
                    var i = 0
                    while (i < words.size) {
                        val kids = owner.listDir(dir) ?: break
                        val end = (words.size downTo i + 1).firstOrNull { kids[words.subList(i, it).joinToString("_")] == true } ?: break
                        dir += "/" + words.subList(i, end).joinToString("_")
                        if (owner.listDir(dir)?.get("icon.png") == false) best = "$dir/icon.png"
                        i = end
                    }
                    best?.let { decode(it) }
                }.getOrNull()
                if (found != null) cache[species] = found else missing.add(species)
                found
            }
        }
    }

    // ícone = tira vertical de quadros: mostra o 1º. A cor do canto vira transparente.
    private fun decode(path: String): ImageBitmap? {
        val bytes = owner.readBytes(path) ?: return null
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val w = src.width
        val h = minOf(src.height, w)
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val bg = px[0]
        for (i in px.indices) if (px[i] == bg) px[i] = 0
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}
