package com.wing.mobileagent.remote

import android.os.Build
import com.wing.mobileagent.config.JsonCodec
import kotlinx.serialization.Serializable
import java.io.File

/** A paired computer: where it is and the host key fingerprint it must show. */
@Serializable
data class RemoteHost(
    val fingerprint: String,
    val name: String,
    val url: String,
    val lastSeenAt: Long = 0,
)

/** What runs the chats: null is this phone, otherwise a paired computer's fingerprint. */
@Serializable
data class RemoteState(
    val deviceName: String = "",
    val current: String? = null,
    val hosts: List<RemoteHost> = emptyList(),
)

/** filesDir/remote/hosts.json: the phone's own known_hosts plus the current runtime. */
class RemoteHosts(private val file: File) {
    @Volatile private var cached: RemoteState? = null

    @Synchronized
    fun state(): RemoteState = cached ?: runCatching {
        JsonCodec.json.decodeFromString<RemoteState>(file.readText())
    }.getOrDefault(RemoteState()).let { s ->
        (if (s.deviceName.isBlank()) s.copy(deviceName = defaultName()) else s).also { cached = it }
    }

    @Synchronized
    fun update(change: (RemoteState) -> RemoteState): RemoteState {
        val next = change(state())
        file.parentFile?.mkdirs()
        file.writeText(JsonCodec.json.encodeToString(RemoteState.serializer(), next))
        cached = next
        return next
    }

    fun current(): RemoteHost? = state().let { s -> s.hosts.firstOrNull { it.fingerprint == s.current } }

    fun find(fingerprint: String): RemoteHost? = state().hosts.firstOrNull { it.fingerprint == fingerprint }

    fun save(host: RemoteHost) = update { s -> s.copy(hosts = s.hosts.filter { it.fingerprint != host.fingerprint } + host) }

    fun remove(fingerprint: String) = update { s ->
        s.copy(hosts = s.hosts.filter { it.fingerprint != fingerprint }, current = s.current.takeIf { it != fingerprint })
    }

    private fun defaultName(): String = listOf(Build.MANUFACTURER, Build.MODEL)
        .filter { !it.isNullOrBlank() }.distinct().joinToString(" ").ifBlank { "Android" }
}
