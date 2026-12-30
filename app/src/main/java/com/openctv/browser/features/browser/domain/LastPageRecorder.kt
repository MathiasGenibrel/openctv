package com.openctv.browser.features.browser.domain

import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Quand mémoriser la page affichée pour « Reprendre la dernière page » ([record] écrit sur la TV). Une page chargée l'est
 * tout de suite. Une adresse changée sans chargement (site monopage) attend [SETTLE_DELAY] sans autre changement : une
 * recherche qui réécrit l'adresse à chaque caractère n'écrit qu'une fois. Quitter la page n'attend pas ([flush]).
 */
class LastPageRecorder(private val scope: CoroutineScope, private val record: (String) -> Unit) {
    private var waitingUrl: String? = null
    private var timer: Job? = null

    fun onPageLoaded(url: String) {
        forget()
        record(url)
    }

    fun onAddressChanged(url: String) {
        forget()
        waitingUrl = url
        timer = scope.launch {
            delay(SETTLE_DELAY)
            flush()
        }
    }

    /** L'écran est quitté ou l'app passe en arrière-plan : l'adresse en attente est mémorisée maintenant. */
    fun flush() {
        val url = waitingUrl ?: return
        waitingUrl = null
        record(url)
    }

    /** « Tout effacer » : l'adresse en attente ne sera pas mémorisée. */
    fun forget() {
        timer?.cancel()
        waitingUrl = null
    }

    companion object {
        val SETTLE_DELAY = 2.seconds
    }
}
