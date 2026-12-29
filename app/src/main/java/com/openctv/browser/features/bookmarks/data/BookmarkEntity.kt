package com.openctv.browser.features.bookmarks.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.time.Instant

/**
 * `url` est l'adresse exacte de la page, sans identifiants, celle que le favori ouvre (sans `/` final ni fragment pour les plus
 * anciens). Les doublons sont écartés avant l'ajout, par `BookmarkUrl.key`.
 */
@Entity(tableName = "bookmarks")
data class BookmarkEntity(
    @PrimaryKey val url: String,
    val title: String,
    val addedAt: Instant,
)
