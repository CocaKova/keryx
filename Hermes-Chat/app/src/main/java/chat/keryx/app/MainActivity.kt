package chat.keryx.app

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import chat.keryx.app.notify.KeryxNotifications
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import chat.keryx.app.transport.matrix.MatrixService
import chat.keryx.app.transport.matrix.MatrixTransport
import chat.keryx.app.data.repository.SettingsRepositoryImpl
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.app.presentation.ui.HermesApp
import chat.keryx.app.theme.HermesChatTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import chat.keryx.app.presentation.ui.components.KeryxType
import chat.keryx.app.presentation.ui.components.LocalRootInkReveal
import chat.keryx.app.presentation.ui.components.inkReveal
import chat.keryx.app.presentation.ui.components.rememberInkReveal

// FragmentActivity (not ComponentActivity): androidx BiometricPrompt can only attach to one.
class MainActivity : androidx.fragment.app.FragmentActivity() {

    private lateinit var viewModel: ChatViewModel

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* best-effort */ }

    // ── Biometric app lock ─────────────────────────────────────────────────
    // The Settings toggle used to be a stub — it saved a preference nothing read. The activity
    // now locks at cold start and whenever the app returns after RELOCK_AFTER_MS in the
    // background; content is replaced (not overlaid) by the lock screen while locked.
    private val locked = androidx.compose.runtime.mutableStateOf(false)

    private fun lockAvailable(): Boolean =
        androidx.biometric.BiometricManager.from(this).canAuthenticate(
            androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK or
                androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL,
        ) == androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS

    private fun promptUnlock() {
        val prompt = androidx.biometric.BiometricPrompt(
            this,
            androidx.core.content.ContextCompat.getMainExecutor(this),
            object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: androidx.biometric.BiometricPrompt.AuthenticationResult) {
                    unlockedOnce = true
                    locked.value = false
                }
                // Error/cancel keeps the lock screen up; its Unlock button re-prompts.
            },
        )
        val info = androidx.biometric.BiometricPrompt.PromptInfo.Builder()
            .setTitle(getString(R.string.note_unlock_title))
            .setAllowedAuthenticators(
                androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
            .build()
        prompt.authenticate(info)
    }

    override fun onStart() {
        super.onStart()
        // Back in the foreground: the roster is the one thing that moved behind the phone's
        // back (a turn from Desktop, a cron continuation, a `sessions.changed` the sleeping
        // socket never delivered). Same cheap pull the drawer makes on open; a no-op before
        // the transport is up, and on Matrix, where sync keeps the list live.
        if (::viewModel.isInitialized) viewModel.refreshRoster()
        val enabled = (application as KeryxApp).settingsRepository.biometricLockEnabled
        guardRecents(enabled && lockAvailable())
        // No enrolled biometrics AND no device credential → never lock, or the user is walled out.
        if (!enabled || !lockAvailable()) { locked.value = false; return }
        val awayMs = System.currentTimeMillis() - lastStoppedAt
        if (!unlockedOnce || awayMs > RELOCK_AFTER_MS) {
            locked.value = true
            promptUnlock()
        }
    }

    override fun onPause() {
        // Re-read here too: the lock may have been switched on in Settings since onStart, and the
        // Recents snapshot is taken as the activity leaves.
        guardRecents((application as KeryxApp).settingsRepository.biometricLockEnabled && lockAvailable())
        super.onPause()
    }

    override fun onStop() {
        lastStoppedAt = System.currentTimeMillis()
        super.onStop()
    }

    /**
     * With the app lock on, Recents must not show the last conversation the lock is guarding.
     * Android 13+ can drop just the Recents snapshot; older versions only have FLAG_SECURE (which
     * also blocks screenshots while locked on, the price of the guard there).
     */
    private fun guardRecents(on: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(!on)
        } else if (on) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private companion object {
        // Process-wide, not per activity: a rotation or a dark-mode switch builds a new
        // activity, and per-instance fields asked for the fingerprint again each time (2.19.1).
        // A cold start still locks: the process is new, so these are too.
        var lastStoppedAt = 0L
        var unlockedOnce = false

        /** Returning within this window skips re-auth (quick app switches stay fluid). */
        const val RELOCK_AFTER_MS = 60_000L
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        // The app's own language below Android 13 (13+ the system applies it).
        super.attachBaseContext(KeryxLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Shared, process-wide instances (created once in KeryxApp). Creating a new MatrixService
        // per activity used to start a second Matrix client on the same DB on every config change.
        val app = application as KeryxApp
        val settingsRepository = app.settingsRepository
        val transport = app.transport

        val factory = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ChatViewModel(
                    transport, settingsRepository, app.archiveStore, app.archiveIndexer,
                    // A background SSE drop must not paint INTERRUPTED (08-25 diagnosis).
                    isAppForeground = { app.isForeground },
                    // Synchronous: the watcher must never see a roster emission for a room
                    // the user is opening before it knows that room is on screen.
                    onOpenRoomChanged = { app.openRoomId = it; it?.let(app::reportConversationOpened) },
                    purgeGatewayFiles = app::purgeGatewayFiles,
                    disablePush = { chat.keryx.app.notify.PushManager.disable(app) },
                    restartPush = { chat.keryx.app.notify.PushManager.restart(app) },
                ) as T
            }
        }
        viewModel = traced("Keryx:viewModel") { ViewModelProvider(this, factory)[ChatViewModel::class.java] }

        // The system asks wait until there is something to keep alive: a signed-in door, not the
        // welcome screen and not the demo (3.0 — a stranger's first sight was two system dialogs).
        lifecycleScope.launch {
            viewModel.isLoggedIn.first { it }
            if (viewModel.isDemo) return@launch
            // Ask once to be exempt from battery optimization. Without this, aggressive OEM power
            // management (Samsung's "deep sleep" / Freecess) freezes the process in the background and
            // kills the Matrix sync, so messages don't arrive until you reopen the app. Granting it lets
            // sync keep running with no persistent notification.
            maybeRequestBatteryExemption(settingsRepository)

            // Ask for notification permission on Android 13+ (no-op on older versions).
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        // Clear a room's notification when it's opened. (KeryxApp.openRoomId itself is set
        // synchronously through the ViewModel hook above — this collector is a dispatch late.)
        lifecycleScope.launch {
            viewModel.currentRoom.collectLatest { room ->
                room?.id?.let { KeryxNotifications.clear(applicationContext, it) }
            }
        }

        // The Missions pulse (2.14.1): while Keryx is on screen, refresh the board for the
        // drawer's needs-you orb and run the mission watcher's check every minute, so a mission
        // ending rings in a minute rather than at WorkManager's 15-minute floor. STARTED-scoped:
        // it starts with the app on screen and is cancelled the moment it leaves — the worker
        // covers the rest, and nothing here keeps the process or the radio up.
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                viewModel.missions.pulse(applicationContext)
            }
        }

        // A notification tap delivers the room id; open it. Only for a fresh intent: a restored
        // activity, or one reopened from Recents, carries the old one again, and replaying it
        // made a second "new chat" or reopened a long-handled notification (2.19.1).
        val replayed = savedInstanceState != null ||
            (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
        if (!replayed) {
            handleNotificationIntent(intent)
            handleAssistIntent(intent)
            handleDeepLink(intent)
            handleTourIntent(intent)
        }

        enableEdgeToEdge()
        setContent {
            val isDarkOverride by viewModel.prefs.isDarkTheme.collectAsState()
            val useDarkTheme = isDarkOverride ?: isSystemInDarkTheme()
            val darkAccent by viewModel.prefs.accentColor.collectAsState()
            val darkAccent2 by viewModel.prefs.accentColor2.collectAsState()
            val lightAccent by viewModel.prefs.accentLight.collectAsState()
            val lightAccent2 by viewModel.prefs.accent2Light.collectAsState()
            // Each mode its own colours (3.0); light wears dark's until it is given its own.
            val currentAccent = if (useDarkTheme) darkAccent else lightAccent ?: darkAccent
            val currentAccent2 = if (useDarkTheme) darkAccent2 else lightAccent2 ?: darkAccent2

            // Keep the status-bar icons legible: light glyphs on our dark (OLED-black) background,
            // dark glyphs in light mode. Without this the clock/battery vanish into the black bar.
            val view = LocalView.current
            SideEffect {
                val window = (view.context as android.app.Activity).window
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !useDarkTheme
            }

            // 3.2 continuity: the theme change spreads over the whole app from what was pressed.
            // Remembered above the theme so the photograph of the old look survives the switch.
            val rootInk = rememberInkReveal()
            HermesChatTheme(darkTheme = useDarkTheme, customAccent = currentAccent, customAccent2 = currentAccent2) {
                CompositionLocalProvider(LocalRootInkReveal provides rootInk) {
                Surface(
                    modifier = Modifier.fillMaxSize().inkReveal(rootInk, MaterialTheme.colorScheme.onSurface),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    // While locked, the chat is REPLACED (not overlaid): nothing renders
                    // underneath, so content can't flash or leak into the app switcher.
                    val isLocked by locked
                    if (isLocked) LockScreen(onUnlock = { promptUnlock() })
                    else HermesApp(viewModel = viewModel)
                }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent)
        handleAssistIntent(intent)
        handleDeepLink(intent)
    }

    /**
     * `keryx://` links (2.16): launcher shortcuts, conversation shortcuts and other apps. A link
     * is consumed once (its data cleared) so a resume doesn't replay it.
     */
    private fun handleDeepLink(intent: Intent?) {
        // feel: a link arriving INTO Keryx, not one leaving it
        if (intent?.action != Intent.ACTION_VIEW || !::viewModel.isInitialized) return
        // A pairing code read by the camera app (3.0) arrives here as a link. Links from outside
        // never pair anything; say where the scanner is instead of opening silently.
        if (chat.keryx.core.pair.PairingLink.looksLikePairing(intent.dataString)) {
            intent.data = null
            viewModel.toast(getString(R.string.app_scan_pairing_inside))
            return
        }
        val link = chat.keryx.core.model.KeryxLink.parse(intent.dataString) ?: return
        intent.data = null
        when (link) {
            is chat.keryx.core.model.KeryxLink.Session ->
                if (link.tapIn) viewModel.requestTapIn(link.id) else viewModel.openRoomById(link.id)
            chat.keryx.core.model.KeryxLink.NewChat -> viewModel.sessions.createSession("") { }
            chat.keryx.core.model.KeryxLink.Composer -> viewModel.summonAssist()
            is chat.keryx.core.model.KeryxLink.Space -> viewModel.requestSpace(link.route)
            is chat.keryx.core.model.KeryxLink.Mission -> viewModel.missions.requestOpenTask(link.taskId)
        }
    }

    /** A relaunch that asked for the tour on arrival (3.0: stepping into the demo). Consumed. */
    private fun handleTourIntent(intent: Intent?) {
        val preset = intent?.getStringExtra(chat.keryx.app.presentation.tour.KeryxTour.EXTRA_TOUR) ?: return
        intent.removeExtra(chat.keryx.app.presentation.tour.KeryxTour.EXTRA_TOUR)
        if (!::viewModel.isInitialized) return
        viewModel.requestTour(chat.keryx.core.tour.TourPreset.of(preset) ?: chat.keryx.core.tour.TourPreset.FULL)
    }

    /** The assist gesture (long-press home/power with Keryx as the assist app) summons the
     *  agent: land on the chat floor with the composer focused, ready to be asked. */
    private fun handleAssistIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_ASSIST && ::viewModel.isInitialized) {
            viewModel.summonAssist()
        }
    }

    /** If launched/resumed from a message notification, open the room it points at. */
    private fun handleNotificationIntent(intent: Intent?) {
        // A mission alert (2.14.1) opens Missions on its card. Consumed like Tap-In: a resume
        // re-delivering the same intent must not pop the sheet back open after it was closed.
        intent?.getStringExtra(KeryxNotifications.EXTRA_MISSION_TASK)?.let { taskId ->
            // 2.15: an alert from another gateway on the fleet moves the app there first — the
            // board is the booted gateway's — and the relaunched process opens the card.
            val gateway = intent.getStringExtra(KeryxNotifications.EXTRA_MISSION_GATEWAY)
            intent.removeExtra(KeryxNotifications.EXTRA_MISSION_TASK)
            intent.removeExtra(KeryxNotifications.EXTRA_MISSION_GATEWAY)
            if (!::viewModel.isInitialized) return
            if (chat.keryx.app.notify.MissionAlertsWorker.tapNeedsSwitch(
                    gateway, viewModel.transportIsDirect, viewModel.doors.fleet.value,
                ) && viewModel.doors.switchGateway(gateway!!)
            ) {
                chat.keryx.app.presentation.ui.components.relaunchApp(this) {
                    putExtra(KeryxNotifications.EXTRA_MISSION_TASK, taskId)
                }
                return
            }
            viewModel.missions.requestOpenTask(taskId)
            return
        }
        val roomId = intent?.getStringExtra(KeryxNotifications.EXTRA_ROOM_ID) ?: return
        // The run notice opens the room already tapped in (2.12); a message notice opens the room.
        val tapIn = intent.getBooleanExtra(KeryxNotifications.EXTRA_TAP_IN, false)
        if (::viewModel.isInitialized) {
            if (tapIn) viewModel.requestTapIn(roomId) else viewModel.openRoomById(roomId)
        }
        // Consumed: a resume without a new intent must not tap in a second time.
        intent.removeExtra(KeryxNotifications.EXTRA_TAP_IN)
        KeryxNotifications.clear(applicationContext, roomId)
    }

    /** One-time system prompt to whitelist the app from battery optimization (keeps sync alive). */
    private fun maybeRequestBatteryExemption(settings: SettingsRepositoryImpl) {
        if (settings.batteryPromptShown) return
        val pm = getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager ?: return
        if (pm.isIgnoringBatteryOptimizations(packageName)) { settings.batteryPromptShown = true; return }
        settings.batteryPromptShown = true
        runCatching {
            @android.annotation.SuppressLint("BatteryLife")
            val intent = android.content.Intent(
                android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                android.net.Uri.parse("package:$packageName"),
            )
            startActivity(intent)
        }
    }
}

/** Shown INSTEAD of the app while the biometric lock is engaged. The system sheet appears on
 *  top automatically; this is what's visible behind it and after a cancel. */
@androidx.compose.runtime.Composable
private fun LockScreen(onUnlock: () -> Unit) {
    androidx.compose.foundation.layout.Column(
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        modifier = Modifier.fillMaxSize(),
    ) {
        chat.keryx.app.presentation.ui.components.KeryxWordmark(fontSize = KeryxType.splash)
        androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp))
        androidx.compose.material3.Text(
            androidx.compose.ui.res.stringResource(R.string.note_locked),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = KeryxType.body,
        )
        androidx.compose.foundation.layout.Spacer(Modifier.height(28.dp))
        androidx.compose.material3.OutlinedButton(onClick = onUnlock) {
            androidx.compose.material3.Icon(
                Icons.Filled.Lock,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
            androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.note_unlock))
        }
    }
}
