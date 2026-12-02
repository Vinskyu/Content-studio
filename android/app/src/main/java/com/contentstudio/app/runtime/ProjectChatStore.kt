package com.contentstudio.app.runtime

import com.contentstudio.app.ui.screens.UiMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * State chat per pasangan (workspace, project) yang hidup DI LUAR composition.
 *
 * Akibatnya:
 *  - user boleh keluar dari layar chat saat agen bekerja; callback stream tetap
 *    menulis ke state milik (workspace, project) itu saja,
 *  - saat layar dibuka lagi, progres yang sedang berjalan langsung tampil,
 *  - balasan tidak pernah nyasar ke Project lain.
 */
object ProjectChatStore {

    data class ChatState(
        val messages: List<UiMessage> = emptyList(),
        val busy: Boolean = false,
        val liveStatus: String = "",
        val note: String = "",
        val noteIsError: Boolean = false,
        val sensitiveToken: String = "",
        val backendRunning: Boolean = false,
        val modelLabel: String = "",
    ) {
        val showsProgress: Boolean get() = busy || backendRunning
    }

    private val _states = MutableStateFlow<Map<String, ChatState>>(emptyMap())
    val states: StateFlow<Map<String, ChatState>> = _states.asStateFlow()

    private val handles = ConcurrentHashMap<String, StudioApi.StreamHandle>()

    fun keyOf(workspace: String, project: String): String =
        RunRegistry.keyOf(workspace, project)

    fun get(workspace: String, project: String): ChatState =
        _states.value[keyOf(workspace, project)] ?: ChatState()

    @Synchronized
    fun update(workspace: String, project: String, transform: (ChatState) -> ChatState) {
        val key = keyOf(workspace, project)
        val current = _states.value[key] ?: ChatState()
        val next = try {
            transform(current)
        } catch (_: Exception) {
            current
        }
        _states.value = _states.value + (key to next)
    }

    fun attachHandle(workspace: String, project: String, handle: StudioApi.StreamHandle) {
        handles[keyOf(workspace, project)] = handle
    }

    fun releaseHandle(workspace: String, project: String) {
        handles.remove(keyOf(workspace, project))
    }

    fun cancelHandle(workspace: String, project: String) {
        try {
            handles.remove(keyOf(workspace, project))?.cancel()
        } catch (_: Exception) {}
    }

    fun reset(workspace: String, project: String) {
        cancelHandle(workspace, project)
        val key = keyOf(workspace, project)
        _states.value = _states.value - key
    }
}
