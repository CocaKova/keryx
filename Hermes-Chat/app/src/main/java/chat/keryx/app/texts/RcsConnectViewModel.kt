package chat.keryx.app.texts

import android.app.Application
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import chat.keryx.app.KeryxApp
import chat.keryx.app.data.remote.HermesStreamClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The "Connect Google Messages" run, held above the screen: the wait loop keeps going while the
 * user is in Google Messages tapping the emoji (Keryx in the background), and across a rotation.
 * It ends with the screen ([onCleared]).
 */
class RcsConnectViewModel(application: Application) : AndroidViewModel(application) {

    sealed interface Phase {
        data object Starting : Phase
        /** Google's sign-in in the WebView. [posting] while the cookies are on their way. */
        data class SignIn(val step: RcsStep, val posting: Boolean = false, val notYet: Boolean = false) : Phase
        data class Emoji(val step: RcsStep) : Phase
        /** The server is busy with no emoji to show yet. */
        data object Waiting : Phase
        data object Done : Phase
        /** [message] is the gateway's own words when it gave any; [unknownStep] = a newer server. */
        data class Failed(val message: String?, val unknownStep: Boolean = false) : Phase
    }

    private val client = RcsBridgeClient.of(application as KeryxApp)
    private val _phase = MutableStateFlow<Phase>(Phase.Starting)
    val phase: StateFlow<Phase> = _phase.asStateFlow()
    private var job: Job? = null

    init { start() }

    fun start() {
        job?.cancel()
        _phase.value = Phase.Starting
        val c = client ?: run { _phase.value = Phase.Failed(null); return }
        job = viewModelScope.launch {
            val first = c.start()
            ensureActive()
            first.fold(onSuccess = { follow(c, it) }, onFailure = { _phase.value = Phase.Failed(it.message) })
        }
    }

    /** The user tapped Continue before every cookie the server needs was there. */
    fun notYet() {
        val p = _phase.value as? Phase.SignIn ?: return
        if (!p.posting) _phase.value = p.copy(notYet = true)
    }

    /**
     * Send the collected cookies (keyed by field id). False when a send is already under way or
     * the screen moved on. The WebView's Google session is wiped right after, whatever the answer.
     */
    fun submit(values: Map<String, String>): Boolean {
        val p = _phase.value as? Phase.SignIn ?: return false
        val c = client ?: return false
        if (p.posting) return false
        _phase.value = p.copy(posting = true, notYet = false)
        job?.cancel()
        job = viewModelScope.launch {
            val next = c.sendCookies(p.step, values)
            wipeWebSession()
            ensureActive()
            next.fold(onSuccess = { follow(c, it.keepIds(p.step)) }, onFailure = { _phase.value = Phase.Failed(it.message) })
        }
        return true
    }

    /** Walk the server's steps until one needs the user's hands (sign-in), or it ends. */
    private suspend fun follow(c: RcsBridgeClient, first: RcsStep) {
        var step = first
        var dropped = 0
        while (true) {
            when (step.type) {
                RcsStep.COOKIES -> { _phase.value = Phase.SignIn(step); return }
                RcsStep.DONE -> { _phase.value = Phase.Done; return }
                RcsStep.EMOJI -> _phase.value = Phase.Emoji(step)
                // Keep the emoji up while the server waits for the tap.
                RcsStep.WAITING -> if (_phase.value !is Phase.Emoji) _phase.value = Phase.Waiting
                else -> { _phase.value = Phase.Failed(step.instructions.ifBlank { null }, unknownStep = true); return }
            }
            val next = c.await(step)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val got = next.getOrNull()
            if (got != null) {
                dropped = 0
                step = got.keepIds(step)
                continue
            }
            val e = next.exceptionOrNull()
            // The gateway refused: say so. A dropped connection (the phone napping while the user
            // was in Messages, a long-poll cut short) is asked again a few times first.
            if (e is HermesStreamClient.GatewayError || ++dropped > MAX_DROPS) {
                _phase.value = Phase.Failed(e?.message)
                return
            }
            delay(RETRY_MS)
        }
    }

    private fun RcsStep.keepIds(prev: RcsStep) = copy(
        loginId = loginId.ifBlank { prev.loginId },
        stepId = stepId.ifBlank { prev.stepId },
    )

    override fun onCleared() {
        job?.cancel()
        wipeWebSession()
        super.onCleared()
    }

    companion object {
        private const val MAX_DROPS = 4
        private const val RETRY_MS = 2_000L

        /**
         * Forget the Google session the sign-in page left in Keryx's WebView: every cookie (Keryx
         * keeps none of its own) and Google's site storage. Other sites' storage — an artifact's
         * saved state — stays. Main thread.
         */
        fun wipeWebSession() {
            runCatching {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
            }
            runCatching {
                val storage = WebStorage.getInstance()
                storage.getOrigins { origins ->
                    origins?.keys?.forEach { key ->
                        val origin = key?.toString() ?: return@forEach
                        val host = runCatching { android.net.Uri.parse(origin).host }.getOrNull().orEmpty()
                        if (GOOGLE_HOSTS.any { host == it.drop(1) || host.endsWith(it) }) storage.deleteOrigin(origin)
                    }
                }
            }
        }

        /** Leading dot: the domain and everything under it. */
        private val GOOGLE_HOSTS = listOf(".google.com", ".gstatic.com", ".googleusercontent.com", ".youtube.com")
    }
}
