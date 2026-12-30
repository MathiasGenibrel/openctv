package com.openctv.browser.features.history.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.openctv.browser.features.history.domain.HistoryPolicy
import java.time.Instant
import kotlinx.coroutines.flow.Flow

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history_entries ORDER BY visitedAt DESC, id DESC")
    fun observeAll(): Flow<List<HistoryEntryEntity>>

    @Query("SELECT * FROM history_entries ORDER BY visitedAt DESC, id DESC LIMIT 1")
    suspend fun latest(): HistoryEntryEntity?

    @Insert
    suspend fun insert(entity: HistoryEntryEntity)

    @Update
    suspend fun update(entity: HistoryEntryEntity)

    @Query("DELETE FROM history_entries WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM history_entries")
    suspend fun deleteAll()

    @Query("DELETE FROM history_entries WHERE visitedAt < :cutoff")
    suspend fun deleteOlderThan(cutoff: Instant)

    /** Ne garde que les [max] visites les plus récentes. */
    @Query(
        "DELETE FROM history_entries WHERE id NOT IN " +
            "(SELECT id FROM history_entries ORDER BY visitedAt DESC, id DESC LIMIT :max)",
    )
    suspend fun keepLatest(max: Int)

    /**
     * Enregistre la page [url] affichée à l'instant [now], lecture et écriture dans la même transaction. La page déjà en
     * tête est complétée (rechargement, titre tardif) ; seule une nouvelle entrée relance l'élagage.
     */
    @Transaction
    suspend fun recordVisit(url: String, title: String, now: Instant) {
        val latest = latest()
        if (latest != null && HistoryPolicy.mergesWithLatest(latest.url, url)) {
            update(latest.copy(title = HistoryPolicy.titleOf(latest.title, title), visitedAt = now))
        } else {
            insert(HistoryEntryEntity(url = url.trim(), title = title.trim(), visitedAt = now))
            prune(now)
        }
    }

    /** Applique les bornes de l'historique ([HistoryPolicy]) : âge, puis nombre d'entrées. */
    @Transaction
    suspend fun prune(now: Instant) {
        deleteOlderThan(HistoryPolicy.cutoff(now))
        keepLatest(HistoryPolicy.MAX_ENTRIES)
    }
}
