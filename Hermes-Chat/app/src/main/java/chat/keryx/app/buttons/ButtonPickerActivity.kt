package chat.keryx.app.buttons

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import chat.keryx.app.KeryxApp
import chat.keryx.app.KeryxLocale
import chat.keryx.app.R
import chat.keryx.app.presentation.ui.components.ButtonPickList
import chat.keryx.app.presentation.ui.components.KeryxRadius
import chat.keryx.app.presentation.ui.components.KeryxSpacing
import chat.keryx.app.presentation.ui.components.KeryxType
import chat.keryx.app.presentation.ui.components.KeryxWordmark
import chat.keryx.app.theme.HermesChatTheme

/**
 * The Quick Settings tile's sheet (3.2): your buttons over whatever you were doing. A tap runs
 * one and the row shows it running, then how it went; leave whenever — the run carries on in the
 * process and the tile shows its result. Honours the app lock like the note sheet does: a button
 * shuts machines down, and the lock is there exactly for that.
 */
class ButtonPickerActivity : androidx.fragment.app.FragmentActivity() {

    private val unlocked = mutableStateOf(true)
    private var unlocking = false

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(KeryxLocale.wrap(newBase))
    }

    override fun onStop() {
        super.onStop()
        if (!unlocking && !isChangingConfigurations) finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as KeryxApp
        val settings = app.settingsRepository
        val lockable = settings.biometricLockEnabled &&
            androidx.biometric.BiometricManager.from(this).canAuthenticate(
                androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            ) == androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
        if (lockable) {
            unlocked.value = false
            promptUnlock()
        }
        val board = app.buttons
        setContent {
            val dark = isSystemInDarkTheme()
            val accent = remember(dark) {
                val d = colorFromHex(settings.accentColorHex, Color(0xFFE55A00))
                if (dark) d else settings.accentColorHexLight?.let { colorFromHex(it, d) } ?: d
            }
            val accent2 = remember(dark) {
                val d = colorFromHex(settings.accentColor2Hex, Color(0xFF8B5CF6))
                if (dark) d else settings.accentColor2HexLight?.let { colorFromHex(it, d) } ?: d
            }
            HermesChatTheme(darkTheme = dark, customAccent = accent, customAccent2 = accent2) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(KeryxRadius.sheet),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val open by unlocked
                    LaunchedEffect(open) { if (open) board.refresh() }
                    Column(Modifier.fillMaxWidth().padding(horizontal = KeryxSpacing.gutter, vertical = KeryxSpacing.l)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            KeryxWordmark(fontSize = KeryxType.headline)
                            Spacer(Modifier.width(KeryxSpacing.m))
                            Text(getString(R.string.btn32_tile), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = KeryxType.body)
                        }
                        Spacer(Modifier.padding(top = KeryxSpacing.m))
                        if (open) {
                            ButtonPickList(
                                board,
                                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun promptUnlock() {
        unlocking = true
        val prompt = androidx.biometric.BiometricPrompt(
            this,
            androidx.core.content.ContextCompat.getMainExecutor(this),
            object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: androidx.biometric.BiometricPrompt.AuthenticationResult) {
                    unlocking = false
                    unlocked.value = true
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    unlocking = false
                    finish()
                }
            },
        )
        prompt.authenticate(
            androidx.biometric.BiometricPrompt.PromptInfo.Builder()
                .setTitle(getString(R.string.note_unlock_title))
                .setAllowedAuthenticators(
                    androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK or
                        androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL,
                )
                .build(),
        )
    }

    private fun colorFromHex(hex: String, fallback: Color): Color =
        runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)
}
