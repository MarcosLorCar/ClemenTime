package com.marcoslorcar.clementime.testing

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class InMemoryPreferences : DataStore<Preferences> {
    override val data = MutableStateFlow(emptyPreferences())
    private val lock = Mutex()
    var updateCount: Int = 0
        private set

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences = lock.withLock {
        updateCount++
        transform(data.value).also { data.value = it }
    }

    suspend fun resetUpdateCount() {
        lock.withLock { updateCount = 0 }
    }
}
