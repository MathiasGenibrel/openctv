package com.openctv.browser.core.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import kotlin.properties.ReadOnlyProperty

/**
 * Fichier de préférences local [name], seule façon d'en déclarer un. Un fichier corrompu est remplacé par des valeurs
 * vides : sans cela, toute lecture et toute écriture échoueraient jusqu'à l'effacement des données de l'app, favoris
 * compris. Les exceptions de sécurité repartent donc de zéro : l'avertissement revient, rien n'est autorisé à tort.
 *
 * [name] désigne un fichier déjà présent sur les TV installées : ne jamais le renommer.
 */
fun localPreferences(name: String): ReadOnlyProperty<Context, DataStore<Preferences>> =
    preferencesDataStore(name = name, corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() })
