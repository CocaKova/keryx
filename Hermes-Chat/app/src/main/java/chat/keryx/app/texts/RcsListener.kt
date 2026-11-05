package chat.keryx.app.texts

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import chat.keryx.app.KeryxApp

/**
 * Android's hook for "Include RCS chats" (3.1). It looks only at the texting apps in
 * [RcsStore.APPS] and only while the switch is on; every other notification is ignored
 * without being read. Android binds it on its own and rebinds it after the process dies, and
 * on connect it catches up on whatever texting notifications are still showing.
 */
class RcsListener : NotificationListenerService() {

    private val store: RcsStore? get() = (applicationContext as? KeryxApp)?.rcs
    private val on: Boolean get() = (applicationContext as? KeryxApp)?.settingsRepository?.textsRcs == true

    override fun onListenerConnected() {
        store?.connected(true)
        if (!on) return
        runCatching { activeNotifications }.getOrNull().orEmpty()
            .filter { it.packageName in RcsStore.APPS }
            .forEach { take(it) }
    }

    override fun onListenerDisconnected() {
        store?.connected(false)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName in RcsStore.APPS && on) take(sbn)
    }

    private fun take(sbn: StatusBarNotification) {
        runCatching { store?.capture(sbn.packageName, sbn.notification) }
            .onFailure { android.util.Log.w("KeryxTexts", "capture failed: ${it.javaClass.simpleName}") }
    }
}
