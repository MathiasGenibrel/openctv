package com.openctv.browser

import android.app.Application
import com.openctv.browser.core.di.appModules
import com.openctv.browser.core.navigation.PageStores
import com.openctv.browser.features.adblock.domain.AdBlockContract
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.android.get
import org.koin.core.context.startKoin

class OpenCtvApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@OpenCtvApplication)
            modules(appModules)
        }
        // Lectures lancées au plus tôt, sans rien bloquer : construire ces objets est léger (le client HTTP
        // n'est créé qu'au premier téléchargement), leurs lectures partent sur le thread d'I/O. D'abord, en
        // parallèle, les stockages que toute page attend pour s'ouvrir (réglages compris : l'écran de démarrage
        // en dépend), puis le cache des listes de filtres (leur mise à jour attend l'affichage de l'application :
        // MainActivity).
        get<PageStores>()
        get<AdBlockContract>().start()
    }
}
