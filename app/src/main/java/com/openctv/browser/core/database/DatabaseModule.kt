package com.openctv.browser.core.database

import androidx.room.Room
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

/** Fournit la base. Chaque feature expose elle-même son DAO dans son module DI. */
val databaseModule = module {
    single {
        // Nom figé, même si le produit s'appelle Reach : une base OpenCTV copiée telle quelle doit être relue.
        Room.databaseBuilder(androidContext(), OpenCtvDatabase::class.java, "openctv.db")
            // Jamais de migration destructive : elle effacerait les favoris.
            .addMigrations(*AllMigrations.toTypedArray())
            .build()
    }
}
