package com.marcoslorcar.clementime

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.worker.FcmTopicManager
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@HiltAndroidApp
class ClemenTimeApplication : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var settingsRepository: SettingsRepository

    private class StartupScope(dispatcher: CoroutineDispatcher = Dispatchers.IO) {
        val scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher)
    }

    private val applicationScope = StartupScope().scope

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        // Configure FCM push subscription once per process (with periodic WorkManager fallback on non-GMS devices).
        applicationScope.launch {
            FcmTopicManager.syncRegistration(this@ClemenTimeApplication, settingsRepository)
        }
    }
}
