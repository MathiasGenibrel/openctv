package com.openctv.browser.core.security

import com.openctv.browser.core.common.DispatcherProvider
import com.openctv.browser.core.common.Resource
import com.openctv.browser.core.storage.StringSetStore
import com.openctv.browser.core.storage.asResourceState
import com.openctv.browser.core.storage.resourceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * [store] contient les exceptions mémorisées, sous leur forme [SiteExceptionCodec] ; illisible, il n'en accorde aucune.
 * [scope] porte la lecture partagée : il vit aussi longtemps que l'application.
 */
class SecurityExceptionsImpl(
    private val store: StringSetStore,
    private val dispatchers: DispatcherProvider,
    scope: CoroutineScope,
) : SecurityExceptionsContract {
    private val session = MutableStateFlow<Set<SiteException>>(emptySet())

    override val persisted: StateFlow<Resource<List<SiteException>>> = store.entries
        .map { stored -> stored.mapNotNull(SiteExceptionCodec::decode).sortedBy { it.host } }
        .asResourceState(scope, dispatchers.io)

    override fun isAllowed(exception: SiteException): Boolean {
        val isAllowedForSession = exception in session.value
        val isRemembered = (persisted.value as? Resource.Success)?.data?.contains(exception) == true
        return isAllowedForSession || isRemembered
    }

    override suspend fun allow(exception: SiteException, isRemembered: Boolean): Resource<Unit> {
        session.update { it + exception }
        if (!isRemembered) return Resource.Success(Unit)
        return write { it + SiteExceptionCodec.encode(exception) }
    }

    override suspend fun remove(exception: SiteException): Resource<Unit> {
        session.update { it - exception }
        return write { it - SiteExceptionCodec.encode(exception) }
    }

    override fun clearSession() {
        session.value = emptySet()
    }

    private suspend fun write(transform: (Set<String>) -> Set<String>): Resource<Unit> =
        withContext(dispatchers.io) { resourceOf { store.update(transform) } }
}
