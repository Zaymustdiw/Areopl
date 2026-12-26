package com.example.ytmusicbase.ui

import android.content.Context
import com.example.ytmusicbase.data.toJson
import com.example.ytmusicbase.data.trackFromJson
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * The last Home shelves, "More like" songs and mood tiles, kept in the cache directory so those
 * screens appear at once on the next launch and are refreshed behind the scenes.
 */
internal class BrowseCache(context: Context) {

    private val dir = context.cacheDir

    class Saved<T>(val data: T, private val savedAt: Long) {
        fun isFresh(maxAgeMs: Long): Boolean = System.currentTimeMillis() - savedAt in 0 until maxAgeMs
    }

    class SavedSimilar(val seedKey: String, val section: SimilarSection)

    fun readHome(): Saved<List<HomeSection>>? = read(HOME) { root ->
        root.getJSONArray("sections").objects()
            .map { s -> HomeSection(s.getString("title"), s.getJSONArray("cards").objects().mapNotNull(::cardFromJson)) }
            .filter { it.cards.isNotEmpty() }
            .takeIf { it.isNotEmpty() }
    }

    fun writeHome(sections: List<HomeSection>) = write(HOME) {
        val saved = sections.map { s ->
            JSONObject().put("title", s.title).put("cards", JSONArray(s.cards.map { cardToJson(it) }))
        }
        put("sections", JSONArray(saved))
    }

    fun readSimilar(): Saved<SavedSimilar>? = read(SIMILAR) { root ->
        val tracks = root.getJSONArray("tracks").objects().mapNotNull(::trackFromJson)
        if (tracks.isEmpty()) null else SavedSimilar(root.getString("seed"), SimilarSection(root.getString("title"), tracks))
    }

    fun writeSimilar(seedKey: String, section: SimilarSection) = write(SIMILAR) {
        put("seed", seedKey)
        put("title", section.title)
        put("tracks", JSONArray(section.tracks.map { it.toJson() }))
    }

    fun readMoods(): Saved<List<Mood>>? = read(MOODS) { root ->
        root.getJSONArray("moods").objects()
            .map { m -> Mood(m.getString("title"), if (m.isNull("color")) null else m.getLong("color")) }
            .takeIf { it.isNotEmpty() }
    }

    fun writeMoods(moods: List<Mood>) = write(MOODS) {
        put("moods", JSONArray(moods.map { JSONObject().put("title", it.title).put("color", it.color ?: JSONObject.NULL) }))
    }

    private fun cardToJson(card: Card): JSONObject = when (card) {
        is SongCard -> JSONObject().put("song", card.track.toJson())
        is LinkCard -> JSONObject()
            .put("kind", card.kind.name)
            .put("id", card.id)
            .put("title", card.title)
            .put("subtitle", card.subtitle ?: JSONObject.NULL)
            .put("image", card.imageUrl ?: JSONObject.NULL)
    }

    private fun cardFromJson(o: JSONObject): Card? {
        o.optJSONObject("song")?.let { return trackFromJson(it)?.let(::SongCard) }
        val kind = LinkKind.entries.firstOrNull { it.name == o.optString("kind") } ?: return null
        return LinkCard(kind, o.getString("id"), o.getString("title"), o.stringOrNull("subtitle"), o.stringOrNull("image"))
    }

    private fun <T : Any> read(name: String, parse: (JSONObject) -> T?): Saved<T>? = try {
        val root = JSONObject(File(dir, name).readText())
        parse(root)?.let { Saved(it, root.getLong("savedAt")) }
    } catch (_: Exception) {
        null
    }

    private fun write(name: String, fill: JSONObject.() -> Unit) {
        try {
            val root = JSONObject().put("savedAt", System.currentTimeMillis())
            root.fill()
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(root.toString())
            tmp.renameTo(File(dir, name))
        } catch (_: Exception) {
            // Only a cache: the next successful load writes it again.
        }
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

    private fun JSONObject.stringOrNull(key: String): String? = if (isNull(key)) null else optString(key)

    private companion object {
        const val HOME = "browse_home.json"
        const val SIMILAR = "browse_similar.json"
        const val MOODS = "browse_moods.json"
    }
}
