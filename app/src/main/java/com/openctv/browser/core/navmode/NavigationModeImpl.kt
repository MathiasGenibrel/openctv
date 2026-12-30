package com.openctv.browser.core.navmode

import com.openctv.browser.core.common.DispatcherProvider
import com.openctv.browser.core.common.Resource
import com.openctv.browser.core.storage.StringSetStore
import com.openctv.browser.core.storage.asResourceState
import com.openctv.browser.core.storage.resourceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * [store] contient les hôtes en mode éléments ; [scope] porte la lecture partagée : il vit aussi longtemps que
 * l'application.
 */
class NavigationModeImpl(
    private val store: StringSetStore,
    private val dispatchers: DispatcherProvider,
    scope: CoroutineScope,
) : NavigationModeContract {
    override val elementHosts: StateFlow<Resource<Set<String>>> = store.entries.asResourceState(scope, dispatchers.io)

    override suspend fun set(host: String, mode: NavigationMode): Resource<Unit> =
        withContext(dispatchers.io) {
            resourceOf {
                store.update { stored -> if (mode == NavigationMode.Elements) stored + host else stored - host }
            }
        }
}
