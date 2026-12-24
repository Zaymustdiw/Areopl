package com.example.ytmusicbase.ui

import android.app.Application
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ytmusicbase.MusicApp
import com.example.ytmusicbase.data.safeMessage
import com.example.ytmusicbase.modules.Track
import com.example.ytmusicbase.modules.toTrack
import com.metrolist.innertubex.pages.AlbumItem
import com.metrolist.innertubex.pages.BrowseLink
import com.metrolist.innertubex.pages.moodsAndGenres
import com.metrolist.innertubex.pages.ArtistItem
import com.metrolist.innertubex.pages.PlaylistItem
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.YTItem
import com.metrolist.innertubex.pages.albumPage
import com.metrolist.innertubex.pages.artistPage
import com.metrolist.innertubex.pages.home
import com.metrolist.innertubex.pages.playlistPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Error(val message: String) : Load<Nothing>
    data class Ready<T>(val data: T) : Load<T>
}

enum class LinkKind { Artist, Album, Playlist }

@Immutable
sealed interface Card

@Immutable
data class SongCard(val track: Track) : Card

@Immutable
data class LinkCard(
    val kind: LinkKind,
    val id: String,
    val title: String,
    val subtitle: String?,
    val imageUrl: String?,
) : Card

@Immutable
data class Mood(val title: String, val color: Long?)

@Immutable
data class HomeSection(val title: String, val cards: List<Card>)

@Immutable
data class SimilarSection(val title: String, val tracks: List<Track>)

@Immutable
data class ArtistSection(val title: String, val songs: List<Track>, val links: List<LinkCard>)

@Immutable
data class ArtistData(
    val id: String,
    val name: String,
    val imageUrl: String?,
    val subscribers: String?,
    val description: String?,
    val sections: List<ArtistSection>,
) {
    /** Tracks of the first song section, used by Play / Shuffle. */
    val topSongs: List<Track> get() = sections.firstOrNull { it.songs.isNotEmpty() }?.songs.orEmpty()
}

@Immutable
data class CollectionData(
    val title: String,
    val subtitle: String?,
    val imageUrl: String?,
    val tracks: List<Track>,
    val artistId: String? = null,
)

/** Remote (YouTube Music) pages, cached per session so tab/back navigation doesn't refetch. */
class BrowseViewModel(application: Application) : AndroidViewModel(application) {

    private val container = getApplication<MusicApp>().container
    private val innerTube = container.innerTube

    private val _home = MutableStateFlow<Load<List<HomeSection>>>(Load.Loading)
    val home: StateFlow<Load<List<HomeSection>>> = _home.asStateFlow()

    private val _similar = MutableStateFlow<SimilarSection?>(null)
    val similar: StateFlow<SimilarSection?> = _similar.asStateFlow()

    private val _artists = MutableStateFlow<Map<String, Load<ArtistData>>>(emptyMap())
    val artists: StateFlow<Map<String, Load<ArtistData>>> = _artists.asStateFlow()

    private val _collections = MutableStateFlow<Map<String, Load<CollectionData>>>(emptyMap())
    val collections: StateFlow<Map<String, Load<CollectionData>>> = _collections.asStateFlow()

    private val _moods = MutableStateFlow<List<Mood>>(emptyList())
    val moods: StateFlow<List<Mood>> = _moods.asStateFlow()

    private var homeJob: Job? = null
    private var similarJob: Job? = null

    // ---- home -----------------------------------------------------------------------------

    fun loadHome(force: Boolean = false) {
        if (!force && (_home.value is Load.Ready || homeJob?.isActive == true)) return
        homeJob?.cancel()
        if (_home.value !is Load.Ready) _home.value = Load.Loading
        homeJob = viewModelScope.launch {
            try {
                val page = innerTube.home()
                val sections = page.sections.mapNotNull { section ->
                    val cards = section.items.mapNotNull { it.toCard() }
                    if (cards.isEmpty()) null else HomeSection(section.title ?: "Suggested for you", cards)
                }
                _home.value = if (sections.isEmpty()) Load.Error("Nothing to show yet") else Load.Ready(sections)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_home.value !is Load.Ready) _home.value = Load.Error(e.safeMessage())
            }
        }
        loadSimilarToLastPlayed()
    }

    /** "More like <last song you played>" from play history. */
    private fun loadSimilarToLastPlayed() {
        val last = container.library.history.value.firstOrNull()?.track ?: run {
            _similar.value = null
            return
        }
        similarJob?.cancel()
        similarJob = viewModelScope.launch {
            try {
                val tracks = container.registry.similarTo(last.ref())
                    .filter { it.key != last.key }
                    .take(15)
                _similar.value = if (tracks.isEmpty()) null else SimilarSection("More like ${last.title}", tracks)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Suggestions are optional; the rest of Home still works.
            }
        }
    }

    /** Mood and genre tiles for the Search tab. */
    fun loadMoods() {
        if (_moods.value.isNotEmpty()) return
        viewModelScope.launch {
            try {
                val page = innerTube.moodsAndGenres()
                _moods.value = page.sections.flatMap { it.items }
                    .filterIsInstance<BrowseLink>()
                    .map { Mood(it.title, it.color) }
                    .distinctBy { it.title }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Tiles are decoration for the search page; fall back to the static suggestions.
            }
        }
    }

    // ---- artist ---------------------------------------------------------------------------

    fun loadArtist(id: String, force: Boolean = false) {
        val current = _artists.value[id]
        if (!force && (current is Load.Ready || current is Load.Loading)) return
        _artists.update { it + (id to Load.Loading) }
        viewModelScope.launch {
            val result: Load<ArtistData> = try {
                val page = innerTube.artistPage(id)
                if (page == null) {
                    Load.Error("Artist not found")
                } else {
                    val sections = page.sections.mapNotNull { s ->
                        val songs = s.items.filterIsInstance<SongItem>().map { it.toTrack() }
                        val links = s.items.filter { it !is SongItem }.mapNotNull { it.toCard() as? LinkCard }
                        if (songs.isEmpty() && links.isEmpty()) {
                            null
                        } else {
                            ArtistSection(s.title ?: if (songs.isNotEmpty()) "Songs" else "More", songs, links)
                        }
                    }
                    Load.Ready(
                        ArtistData(
                            id = id,
                            name = page.artist.title,
                            imageUrl = page.artist.thumbnail?.withImageSize(800),
                            subscribers = page.subscriberCountText,
                            description = page.description?.takeIf { it.isNotBlank() },
                            sections = sections,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Load.Error(e.safeMessage())
            }
            _artists.update { it + (id to result) }
        }
    }

    // ---- albums and remote playlists ------------------------------------------------------

    fun loadCollection(kind: LinkKind, id: String, force: Boolean = false) {
        val key = collectionKey(kind, id)
        val current = _collections.value[key]
        if (!force && (current is Load.Ready || current is Load.Loading)) return
        _collections.update { it + (key to Load.Loading) }
        viewModelScope.launch {
            val result: Load<CollectionData> = try {
                if (kind == LinkKind.Album) loadAlbum(id) else loadPlaylist(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Load.Error(e.safeMessage())
            }
            _collections.update { it + (key to result) }
        }
    }

    private suspend fun loadAlbum(id: String): Load<CollectionData> {
        val page = innerTube.albumPage(id) ?: return Load.Error("Album not found")
        val album = page.album
        val artistName = album.artists.joinToString(", ") { it.name }
        val cover = album.thumbnail?.withImageSize(800)
        val tracks = page.songs.map { song ->
            val t = song.toTrack()
            t.copy(
                artworkUrl = t.artworkUrl ?: cover,
                artist = t.artist.ifBlank { artistName },
                artistId = t.artistId ?: album.artists.firstOrNull()?.id,
            )
        }
        return Load.Ready(
            CollectionData(
                title = album.title,
                subtitle = listOfNotNull(artistName.ifBlank { null }, album.year?.toString()).joinToString(" - ").ifBlank { null },
                imageUrl = cover,
                tracks = tracks,
                artistId = album.artists.firstOrNull()?.id,
            ),
        )
    }

    private suspend fun loadPlaylist(id: String): Load<CollectionData> {
        val page = innerTube.playlistPage(id) ?: return Load.Error("Playlist not found")
        val tracks = page.items.items.filterIsInstance<SongItem>().map { it.toTrack() }
        return Load.Ready(
            CollectionData(
                title = page.playlist.title,
                subtitle = listOfNotNull(page.playlist.author?.name, page.countText).joinToString(" - ").ifBlank { null },
                imageUrl = page.playlist.thumbnail?.withImageSize(800),
                tracks = tracks,
            ),
        )
    }

    companion object {
        fun collectionKey(kind: LinkKind, id: String) = "${kind.name}:$id"
    }
}

internal fun YTItem.toCard(): Card? = when (this) {
    is SongItem -> SongCard(toTrack())
    is AlbumItem -> LinkCard(
        LinkKind.Album,
        id,
        title,
        listOfNotNull(artists.joinToString(", ") { it.name }.ifBlank { null }, year?.toString()).joinToString(" - ").ifBlank { null },
        thumbnail?.withImageSize(400),
    )
    is ArtistItem -> LinkCard(LinkKind.Artist, id, title, subtitle, thumbnail?.withImageSize(400))
    is PlaylistItem -> LinkCard(LinkKind.Playlist, playlistId, title, author?.name ?: subtitle, thumbnail?.withImageSize(400))
    else -> null
}
