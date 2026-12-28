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

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences = lock.withLock {
        transform(data.value).also { data.value = it }
    }
}

class CountingPreferences(private val delegate: InMemoryPreferences = InMemoryPreferences()) :
    DataStore<Preferences> by delegate {
    var writeCalls = 0

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
        writeCalls++
        return delegate.updateData(transform)
    }
}
