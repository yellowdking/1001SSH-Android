package com.gravityssh.app.shared

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** App-wide transient message bus (snackbar); injected into every slice store. */
class Toaster {
    private val _events = MutableSharedFlow<String>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<String> = _events.asSharedFlow()

    fun show(message: String) {
        if (message.isNotBlank()) _events.tryEmit(message)
    }
}

fun Throwable.userMessage(fallback: String = "操作失败"): String =
    message?.takeIf { it.isNotBlank() } ?: fallback
