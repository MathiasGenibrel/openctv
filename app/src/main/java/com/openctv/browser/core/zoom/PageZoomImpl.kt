package com.openctv.browser.core.zoom

import com.openctv.browser.core.common.DispatcherProvider
import com.openctv.browser.core.common.Resource
import com.openctv.browser.core.storage.StringSetStore
import com.openctv.browser.core.storage.asResourceState
import com.openctv.browser.core.storage.resourceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * [store] contient les zooms par site, sous leur forme [SiteZoomCodec] ; [scope] porte la lecture partagée : il vit
 * aussi longtemps que l'application.
 */
class PageZoomImpl(
    private val store: StringSetStore,
    private val dispatchers: DispatcherProvider,
    scope: CoroutineScope,
) : PageZoomContract {
    override val sites: StateFlow<Resource<List<SiteZoom>>> = store.entries
        .map { stored -> stored.mapNotNull(SiteZoomCodec::decode).sortedBy { it.host } }
        .asResourceState(scope, dispatchers.io)

    override suspend fun set(host: String, zoom: PageZoom): Resource<Unit> = write { stored ->
        stored.filterNot { SiteZoomCodec.decode(it)?.host == host }.toSet() + SiteZoomCodec.encode(SiteZoom(host, zoom))
    }

    override suspend fun remove(host: String): Resource<Unit> = write { stored ->
        stored.filterNot { SiteZoomCodec.decode(it)?.host == host }.toSet()
    }

    private suspend fun write(transform: (Set<String>) -> Set<String>): Resource<Unit> =
        withContext(dispatchers.io) { resourceOf { store.update(transform) } }
}
