package com.odinwinchester.windowshome

import java.text.Collator
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

enum class Kind(val title: String) {
    APP("Aplicativo"), FOLDER("Pasta"), PEOPLE("Pessoas"), PHOTOS("Fotos"),
    CALENDAR("Calendário"), CLOCK("Relógio"), NOTIFICATIONS("Notificações"), WEATHER("Clima")
}

enum class Size(val width: Int, val height: Int, val label: String) {
    SMALL(1, 1, "1×1"), MEDIUM(2, 2, "2×2"),
    MEDIUM_WIDE(3, 2, "3×2"), MEDIUM_LARGE(3, 3, "3×3"),
    WIDE(4, 2, "4×2"), LARGE(4, 4, "4×4"),
    FULL_WIDE(6, 2, "6×2"), FULL_LARGE(6, 3, "6×3")
}

data class Cell(val column: Int, val row: Int)

data class Tile(
    val id: String = UUID.randomUUID().toString(),
    val kind: Kind,
    val title: String = kind.title,
    val size: Size = Size.MEDIUM,
    val cell: Cell = Cell(0, 0),
    val color: Int? = null,
    val image: String? = null,
    val app: String? = null,
    val children: List<FolderApp> = emptyList(),
    val motion: TileMotionConfig? = null,
    val colorFace: TileColorFace? = null
)

data class FolderApp(val key: String, val label: String)

object TileGrid {
    const val columns = 6

    fun fits(tiles: List<Tile>, tile: Tile, cell: Cell): Boolean {
        val w = tile.size.width
        val h = tile.size.height
        return cell.column in 0..(columns - w) && cell.row in 0..10000 &&
            tiles.none {
                it.id != tile.id && cell.column < it.cell.column + it.size.width &&
                    cell.column + w > it.cell.column && cell.row < it.cell.row + it.size.height &&
                    cell.row + h > it.cell.row
            }
    }

    fun place(tiles: List<Tile>, tile: Tile, preferred: Cell? = null): List<Tile> {
        val bottom = tiles.maxOfOrNull { it.cell.row + it.size.height } ?: 0
        val candidates = (0..(bottom + tile.size.height).coerceAtMost(10000)).asSequence().flatMap { row ->
            (0..columns - tile.size.width).asSequence().map { Cell(it, row) }
        }.filter { fits(tiles, tile, it) }
        val target = if (preferred == null) candidates.firstOrNull() else candidates.minByOrNull {
            abs(it.row - preferred.row) + abs(it.column - preferred.column)
        }
        if (target == null) return tiles
        val positioned = tile.copy(cell = target)
        return if (tiles.any { it.id == tile.id }) tiles.map { if (it.id == tile.id) positioned else it }
        else tiles + positioned
    }

    fun group(tiles: List<Tile>, source: Tile, target: Tile): List<Tile> {
        if (source.id == target.id || source.kind != Kind.APP || source.app == null) return tiles
        val member = FolderApp(source.app, source.title)
        val folder = when (target.kind) {
            Kind.APP -> target.app?.let {
                target.copy(kind = Kind.FOLDER, title = "Pasta", app = null,
                    children = listOf(FolderApp(it, target.title), member).distinctBy(FolderApp::key))
            } ?: return tiles
            Kind.FOLDER -> target.copy(children = (target.children + member).distinctBy(FolderApp::key))
            else -> return tiles
        }
        if (folder.children.size < 2) return tiles
        return tiles.filterNot { it.id == source.id }.map { if (it.id == target.id) folder else it }
    }

    fun removeFromFolder(tiles: List<Tile>, folder: Tile, key: String): List<Tile> {
        val member = folder.children.firstOrNull { it.key == key } ?: return tiles
        val remaining = folder.children.filterNot { it.key == key }
        val changed = tiles.mapNotNull {
            if (it.id != folder.id) it else when (remaining.size) {
                0 -> null
                1 -> it.copy(kind = Kind.APP, title = remaining.single().label, app = remaining.single().key,
                    children = emptyList())
                else -> it.copy(children = remaining)
            }
        }
        val placed = place(changed, Tile(kind = Kind.APP, title = member.label, app = member.key))
        return if (placed == changed) tiles else placed
    }
}

object TileCodec {
    fun encode(tiles: List<Tile>): String {
        require(WidgetIdentity.hasUniqueInstances(tiles)) { "A widget host ID can belong to only one tile" }
        return JSONArray().apply {
        tiles.forEach { tile ->
            put(JSONObject().apply {
                put("id", tile.id); put("kind", tile.kind.name); put("title", tile.title)
                put("size", tile.size.name); put("x", tile.cell.column); put("y", tile.cell.row)
                put("color", tile.color); put("image", tile.image); put("app", tile.app)
                put("children", JSONArray().apply {
                    tile.children.forEach { put(JSONObject().put("key", it.key).put("label", it.label)) }
                })
                tile.motion?.let { put("motion", it.toJson()) }
                tile.colorFace?.let { put("color_face", it.toJson()) }
            })
        }
        }.toString()
    }

    fun decode(raw: String): List<Tile> {
        val array = JSONArray(raw)
        val tiles = mutableListOf<Tile>()
        val widgetIds = mutableSetOf<Int>()
        for (i in 0 until array.length()) {
            val t = array.getJSONObject(i)
            val members = t.optJSONArray("children") ?: JSONArray()
            val motion = t.optJSONObject("motion")?.let { json ->
                runCatching { TileMotionConfig.fromJson(json) }.getOrNull()
            }
            val colorFace = t.optJSONObject("color_face")?.let { json ->
                runCatching { TileColorFace.fromJson(json) }.getOrNull()
            }
            val tile = Tile(t.getString("id"), Kind.valueOf(t.getString("kind")), t.getString("title"),
                Size.valueOf(t.getString("size")), Cell(t.getInt("x"), t.getInt("y")),
                t.optInt("color").takeUnless { t.isNull("color") },
                t.optString("image").takeUnless { t.isNull("image") },
                t.optString("app").takeUnless { t.isNull("app") },
                (0 until members.length()).map { members.getJSONObject(it) }
                    .map { FolderApp(it.getString("key"), it.getString("label")) },
                motion,
                colorFace
            )
            // Older/corrupt layouts may contain the same Android host ID more than once.
            // Keep the first tile and discard later aliases without releasing the shared host ID.
            val hostId = widgetId(tile.app)
            if (hostId != null && !widgetIds.add(hostId)) continue
            require(tiles.none { it.id == tile.id } && TileGrid.fits(tiles, tile, tile.cell))
            tiles.add(tile)
        }
        return tiles
    }
}

object AppSearch {
    fun normalize(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)

    fun section(value: String): String = normalize(value).firstOrNull()
        ?.takeIf { it.isLetter() }?.uppercase(Locale.ROOT) ?: "#"

    fun <T> filter(entries: List<T>, query: String, label: (T) -> String): List<T> {
        val needle = normalize(query.trim())
        val collator = Collator.getInstance()
        return entries.filter { normalize(label(it)).contains(needle) }
            .sortedWith { a, b -> collator.compare(label(a), label(b)) }
    }
}

enum class Page { HOME, APPS }

object Navigation {
    fun swipe(page: Page, deltaX: Float, deltaY: Float, threshold: Float): Page =
        if (abs(deltaX) < threshold || abs(deltaX) <= abs(deltaY) * 1.35f) page
        else if (deltaX < 0) Page.APPS else Page.HOME
}
