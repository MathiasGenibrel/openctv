package com.openctv.browser.core.storage

import com.openctv.browser.core.common.Resource
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn

private val RetryStep = 1.seconds
private const val MaxRetrySteps = 10L

/**
 * Lecture d'un stockage en [Resource]. Un échec émet [Resource.Error] tout de suite (le démarrage attend la fin de
 * `Loading`, pas celle des essais), puis la lecture est retentée après 1 s, 2 s… 10 s au plus, tant qu'elle échoue : une
 * erreur passagère ne fige pas la valeur jusqu'au redémarrage de l'app.
 */
fun <T> Flow<T>.asResource(): Flow<Resource<T>> =
    map<T, Resource<T>> { Resource.Success(it) }
        .retryWhen { cause, attempt ->
            emit(Resource.Error(cause.message))
            delay(RetryStep * (attempt + 1).coerceAtMost(MaxRetrySteps).toInt())
            true
        }

/**
 * [asResource] partagé tout de suite dans [scope], qui vit autant que l'application : `Loading` jusqu'à la première
 * lecture, faite sur [dispatcher].
 */
fun <T> Flow<T>.asResourceState(scope: CoroutineScope, dispatcher: CoroutineDispatcher): StateFlow<Resource<T>> =
    asResource().flowOn(dispatcher).stateIn(scope, SharingStarted.Eagerly, Resource.Loading)

/** Écriture dans un stockage : un échec devient [Resource.Error], l'annulation passe. */
suspend fun resourceOf(write: suspend () -> Unit): Resource<Unit> =
    try {
        write()
        Resource.Success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Resource.Error(e.message)
    }
