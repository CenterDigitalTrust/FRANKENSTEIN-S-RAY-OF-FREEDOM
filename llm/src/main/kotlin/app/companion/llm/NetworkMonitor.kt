package app.companion.llm

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** Доступна ли сеть для запроса к OpenAI (16.4). В тестах подменяется лямбдой. */
fun interface NetworkMonitor {
    fun isAvailable(): Boolean
}

/** Android-реализация: активная сеть с доступом в Интернет, проверенным системой (`NET_CAPABILITY_VALIDATED`). */
class AndroidNetworkMonitor(context: Context) : NetworkMonitor {
    private val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)

    override fun isAvailable(): Boolean {
        val manager = connectivity ?: return false
        val caps = manager.getNetworkCapabilities(manager.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}
