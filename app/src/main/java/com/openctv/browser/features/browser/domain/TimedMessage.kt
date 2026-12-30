package com.openctv.browser.features.browser.domain

import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Message qui s'efface seul après [duration] : [current] revient alors à `null`. Un nouveau message remplace celui qui est
 * affiché et reste, lui aussi, toute sa durée.
 */
class TimedMessage<T : Any>(private val scope: CoroutineScope, private val duration: Duration) {
    private val _current = MutableStateFlow<T?>(null)
    val current: StateFlow<T?> = _current.asStateFlow()
    private var timer: Job? = null

    fun show(message: T) {
        _current.value = message
        timer?.cancel()
        timer = scope.launch {
            delay(duration)
            _current.value = null
        }
    }
}
