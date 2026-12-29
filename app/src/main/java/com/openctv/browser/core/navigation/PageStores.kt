package com.openctv.browser.core.navigation

import com.openctv.browser.core.common.Resource
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/**
 * Stockages dont dépend l'ouverture d'une page (réglages, exceptions de sécurité, zooms et modes de navigation par site).
 * Ouverte avant leur lecture, une page HTTP autorisée tomberait sur son avertissement, et une page zoomée se remettrait en
 * page sous les yeux de l'utilisateur. Un stockage illisible compte comme lu : la page s'ouvre avec les valeurs par défaut.
 */
class PageStores(private vararg val stores: StateFlow<Resource<*>>) {
    val areRead: Boolean get() = stores.none { it.value is Resource.Loading }

    suspend fun awaitRead() = stores.forEach { store -> store.first { it !is Resource.Loading } }
}
