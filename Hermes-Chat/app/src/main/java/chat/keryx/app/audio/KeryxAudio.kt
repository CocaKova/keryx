package chat.keryx.app.audio

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * The app's side of [KeryxAudioService]: one player for the whole app, so starting a track in one
 * bubble stops the one before it, and a track keeps playing when its bubble scrolls away.
 *
 * Cards read [state] (which track is loaded, playing or not, its length) and ask [position] for
 * the playhead while they are on screen; nothing here ticks on its own.
 */
object KeryxAudio {
    data class State(
        /** The loaded track's key (the message's load key), or null when nothing is loaded. */
        val key: String? = null,
        val playing: Boolean = false,
        /** True while the player is fetching or buffering — the card shows it is on its way. */
        val loading: Boolean = false,
        val durationMs: Long = 0L,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var controller: MediaController? = null
    private var connecting = false
    private val waiting = mutableListOf<(MediaController) -> Unit>()

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = publish(player)
    }

    private fun publish(p: Player) {
        val key = p.currentMediaItem?.mediaId
        _state.value = State(
            key = key,
            playing = p.isPlaying,
            loading = p.playbackState == Player.STATE_BUFFERING && p.playWhenReady,
            durationMs = p.duration.takeIf { it > 0 } ?: 0L,
        )
    }

    private fun withController(context: Context, block: (MediaController) -> Unit) {
        controller?.let { return block(it) }
        waiting += block
        if (connecting) return
        connecting = true
        val app = context.applicationContext
        val future = MediaController.Builder(app, SessionToken(app, ComponentName(app, KeryxAudioService::class.java))).buildAsync()
        future.addListener({
            connecting = false
            val c = runCatching { future.get() }.getOrNull()
            if (c == null) { waiting.clear(); return@addListener }
            c.addListener(listener)
            controller = c
            publish(c)
            waiting.toList().also { waiting.clear() }.forEach { it(c) }
        }, ContextCompat.getMainExecutor(app))
    }

    /** Play [file] as track [key]; if it is already the loaded track, toggle play/pause instead. */
    fun toggle(context: Context, key: String, file: File, title: String) {
        withController(context) { c ->
            if (c.currentMediaItem?.mediaId == key) {
                if (c.isPlaying) c.pause()
                else {
                    if (c.playbackState == Player.STATE_ENDED) c.seekTo(0)
                    c.play()
                }
                return@withController
            }
            c.setMediaItem(
                MediaItem.Builder()
                    .setMediaId(key)
                    .setUri(android.net.Uri.fromFile(file))
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(title)
                            .setArtist("Keryx")
                            .build(),
                    )
                    .build(),
            )
            c.prepare()
            c.play()
        }
    }

    /** The playhead of track [key], or 0 when another track (or none) is loaded. */
    fun position(key: String): Long =
        controller?.takeIf { it.currentMediaItem?.mediaId == key }?.currentPosition ?: 0L

    fun seek(key: String, toMs: Long) {
        controller?.takeIf { it.currentMediaItem?.mediaId == key }?.seekTo(toMs)
    }
}
