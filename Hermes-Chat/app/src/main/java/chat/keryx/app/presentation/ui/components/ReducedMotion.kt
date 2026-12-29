package chat.keryx.app.presentation.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/**
 * The app's one reduced-motion signal, provided at the root ([rememberSystemReducedMotion]) so the
 * dozens of [rememberReducedMotion] reads (several per message bubble) share one receiver and one
 * observer instead of registering their own. Null where no root provided it (a separate activity's
 * window): [rememberReducedMotion] then listens for itself, so it is right everywhere.
 */
val LocalReducedMotion = staticCompositionLocalOf<State<Boolean>?> { null }

/**
 * True while the device asks for less motion: Battery Saver is on, or the system's animator
 * duration scale is 0 ("Remove animations" / "Animator duration scale: off" in Developer options,
 * which accessibility users set). Decorative always-on animations (the braille snake, breathing
 * glows) check this and hold a static frame instead — each one is an infinite frame-clock client
 * that keeps the GPU compositing at 60fps for pure ornament, which is exactly what such a user
 * asked us not to do. Live-updates, so flipping either setting mid-session takes effect at once.
 */
@Composable
fun rememberReducedMotion(): State<Boolean> = LocalReducedMotion.current ?: rememberSystemReducedMotion()

/**
 * Listens to the system for [rememberReducedMotion]: the Battery Saver broadcast and the animator
 * duration scale setting. Call it once at a window's root and provide it as [LocalReducedMotion];
 * everything else reads [rememberReducedMotion].
 */
@Composable
fun rememberSystemReducedMotion(): State<Boolean> {
    val context = LocalContext.current
    val pm = remember(context) { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    val reduced = remember(context) { mutableStateOf(systemWantsLessMotion(context, pm)) }
    DisposableEffect(context) {
        val refresh = { reduced.value = systemWantsLessMotion(context, pm) }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) = refresh()
        }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = refresh()
        }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        context.contentResolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        // Either could have changed between the first read and registering.
        refresh()
        onDispose {
            context.unregisterReceiver(receiver)
            context.contentResolver.unregisterContentObserver(observer)
        }
    }
    return reduced
}

private fun systemWantsLessMotion(context: Context, pm: PowerManager?): Boolean {
    if (pm?.isPowerSaveMode == true) return true
    val scale = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }.getOrDefault(1f)
    return scale == 0f
}
