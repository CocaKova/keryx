package chat.keryx.app.buttons

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import chat.keryx.app.KeryxApp
import chat.keryx.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Quick Settings tile for action buttons (3.2): "Run a button", two swipes from anywhere.
 *
 * A tap opens [ButtonPickerActivity] — the buttons in a small sheet over whatever you were
 * doing; one more tap runs one. The tile itself says what is going on: ACTIVE while a button is
 * running, its subtitle the newest result, so the shade answers "did it work?" on its own.
 * Built like [chat.keryx.app.note.NoteTileService]: it reads the process's board and dials
 * nothing itself.
 */
class ButtonTileService : TileService() {

    private var watch: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        val app = applicationContext as? KeryxApp ?: return
        val board = app.buttons
        watch?.cancel()
        watch = app.appScope.launch {
            combine(board.buttons, board.runs) { buttons, runs ->
                val going = runs.values.any { it == ButtonBoard.Run.Going }
                val last = buttons.firstNotNullOfOrNull { b -> (runs[b.id] as? ButtonBoard.Run.Over)?.let { b to it } }
                Triple(buttons.isNotEmpty(), going, last?.let { (b, over) -> b.label to over.ok })
            }
                .distinctUntilChanged()
                .collect { (any, going, last) -> withContext(Dispatchers.Main) { paint(any, going, last) } }
        }
    }

    override fun onStopListening() {
        watch?.cancel()
        watch = null
        super.onStopListening()
    }

    private fun paint(any: Boolean, going: Boolean, last: Pair<String, Boolean>?) {
        val tile = qsTile ?: return
        tile.state = when {
            going -> Tile.STATE_ACTIVE
            any -> Tile.STATE_INACTIVE
            else -> Tile.STATE_UNAVAILABLE
        }
        tile.label = getString(R.string.btn32_tile)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_stat_keryx)
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = when {
                last != null -> last.first + " · " + getString(if (last.second) R.string.btn32_done else R.string.sched32_didnt_finish_short)
                else -> null
            }
        }
        runCatching { tile.updateTile() }
    }

    override fun onClick() {
        super.onClick()
        // A button changes things on your machines: behind the keyguard that is not yours yet.
        if (isLocked) unlockAndRun { open() } else open()
    }

    private fun open() {
        val intent = Intent(this, ButtonPickerActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
