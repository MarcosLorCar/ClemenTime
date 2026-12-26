package com.marcoslorcar.clementime.testing

import com.marcoslorcar.clementime.data.SettingsRepository

fun inMemorySettingsRepository(): SettingsRepository = SettingsRepository(InMemoryPreferences())

suspend fun inMemorySettingsRepository(seed: suspend SettingsRepository.() -> Unit): SettingsRepository =
    SettingsRepository(InMemoryPreferences()).apply {
        seed()
    }
