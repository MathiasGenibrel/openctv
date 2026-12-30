package com.openctv.browser.features.history.data

import com.openctv.browser.core.security.WebAddress.withoutCredentials
import com.openctv.browser.features.history.domain.HistoryEntry

/** Une ancienne visite peut porter un mot de passe dans son adresse : ni affiché, ni rouvert. */
fun HistoryEntryEntity.toDomain() = HistoryEntry(id = id, url = withoutCredentials(url), title = title, visitedAt = visitedAt)
