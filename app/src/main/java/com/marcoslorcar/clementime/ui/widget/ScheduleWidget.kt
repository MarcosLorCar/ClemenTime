package com.marcoslorcar.clementime.ui.widget

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceTheme
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.currentState
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import com.marcoslorcar.clementime.MainActivity
import com.marcoslorcar.clementime.data.ScheduleDao
import com.marcoslorcar.clementime.data.SettingsRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

private const val TAG = "ScheduleWidget"

@Suppress("TooGenericExceptionCaught")
internal suspend fun loadInitialScheduleWidgetData(
    dataFlow: Flow<ScheduleWidgetData>,
    onFailure: (Exception) -> Unit = { Log.w(TAG, "Failed to load initial widget data", it) },
): ScheduleWidgetData? =
    try {
        dataFlow.first()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onFailure(e)
        null
    }

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ScheduleWidgetEntryPoint {
    fun scheduleDao(): ScheduleDao

    fun settingsRepository(): SettingsRepository
}

class ScheduleWidget : GlanceAppWidget() {

    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val entryPoint =
            try {
                EntryPointAccessors.fromApplication(
                    context.applicationContext,
                    ScheduleWidgetEntryPoint::class.java,
                )
            } catch (_: Throwable) {
                null
            }
        val widgetDataFlow = entryPoint?.let {
            observeScheduleWidgetData(
                scheduleDao = it.scheduleDao(),
                settingsRepository = it.settingsRepository(),
            )
        }
        val initialData = widgetDataFlow?.let { loadInitialScheduleWidgetData(it) }

        provideContent {
            val prefs = currentState<Preferences>()
            val todayStr = java.time.LocalDate.now().toString()
            val savedOffset = prefs[DAY_OFFSET_KEY] ?: 0
            val dayOffset =
                resolveEffectiveDayOffset(
                    savedOffset = savedOffset,
                    lastNavigatedDate = prefs[NAVIGATED_DATE_KEY],
                    todayDate = todayStr,
                )

            val launchAppAction =
                remember(context) {
                    val intent =
                        Intent().apply {
                            component = ComponentName(context, MainActivity::class.java)
                            action = Intent.ACTION_MAIN
                            addCategory(Intent.CATEGORY_LAUNCHER)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        }
                    actionStartActivity(intent)
                }

            GlanceTheme {
                if (widgetDataFlow == null || initialData == null) {
                    WidgetErrorState()
                } else {
                    val widgetData by widgetDataFlow.collectAsState(initial = initialData)
                    val isDarkTheme =
                        when (widgetData.themeMode) {
                            "light" -> false
                            "dark" -> true
                            else -> {
                                (context.resources.configuration.uiMode and
                                    android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                                    android.content.res.Configuration.UI_MODE_NIGHT_YES
                            }
                        }

                    ScheduleWidgetContent(
                        dayOffset = dayOffset,
                        subjectsWithSlots = widgetData.subjectsWithSlots,
                        highContrast = widgetData.highContrast,
                        isDarkTheme = isDarkTheme,
                        selectedTheme = widgetData.selectedTheme,
                        launchAppAction = launchAppAction,
                    )
                }
            }
        }
    }

    suspend fun updateAll(context: Context): Int {
        val manager = GlanceAppWidgetManager(context)
        val glanceIds = manager.getGlanceIds(ScheduleWidget::class.java)
        if (glanceIds.isEmpty()) return 0
        val todayStr = java.time.LocalDate.now().toString()
        glanceIds.forEach { glanceId ->
            updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) { prefs ->
                prefs.toMutablePreferences().apply {
                    val current = this[REFRESH_KEY] ?: 0
                    this[REFRESH_KEY] = current + 1
                    this[DAY_OFFSET_KEY] = 0
                    this[NAVIGATED_DATE_KEY] = todayStr
                }
            }
            update(context, glanceId)
        }
        return glanceIds.size
    }
}

val REFRESH_KEY = androidx.datastore.preferences.core.intPreferencesKey("refresh_count")
