package com.marcoslorcar.clementime.ui.screens.onboarding

import android.Manifest
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.data.SyncMode
import com.marcoslorcar.clementime.ui.theme.ClemenTimeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SyncModePageTest {

    @get:Rule val composeRule = createComposeRule()

    private fun getString(resId: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(resId)

    private fun grantPostNotificationsPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.uiAutomation.grantRuntimePermission(
                instrumentation.targetContext.packageName,
                Manifest.permission.POST_NOTIFICATIONS,
            )
        }
    }

    @Test
    fun syncModePage_displaysBothOptionCardsWithTitlesBadgesAndDescriptions() {
        composeRule.setContent {
            ClemenTimeTheme {
                SyncModePage(
                    selectedMode = null,
                    onModeSelected = {},
                )
            }
        }

        composeRule.onNodeWithText(getString(R.string.sync_mode_title)).assertIsDisplayed()
        composeRule.onNodeWithText(getString(R.string.sync_mode_online_title)).assertIsDisplayed()
        composeRule.onNodeWithText(getString(R.string.sync_mode_online_badge)).assertIsDisplayed()
        composeRule.onNodeWithText(getString(R.string.sync_mode_online_desc)).assertIsDisplayed()
        composeRule.onNodeWithText(getString(R.string.sync_mode_offline_title)).assertIsDisplayed()
        composeRule.onNodeWithText(getString(R.string.sync_mode_offline_badge)).assertIsDisplayed()
        composeRule.onNodeWithText(getString(R.string.sync_mode_offline_desc)).assertIsDisplayed()
    }

    @Test
    fun syncModePage_togglesSelectionAndInvokesCallbackWithMatchingMode() {
        var selectedMode by mutableStateOf<SyncMode?>(null)
        val selectedModes = mutableListOf<SyncMode>()
        val onlineTitle = getString(R.string.sync_mode_online_title)
        val offlineTitle = getString(R.string.sync_mode_offline_title)

        grantPostNotificationsPermissionIfNeeded()

        composeRule.setContent {
            ClemenTimeTheme {
                SyncModePage(
                    selectedMode = selectedMode,
                    onModeSelected = { mode ->
                        selectedMode = mode
                        selectedModes.add(mode)
                    },
                )
            }
        }

        composeRule.onNodeWithText(offlineTitle).performClick()
        assertEquals(SyncMode.OFFLINE, selectedMode)
        assertEquals(listOf(SyncMode.OFFLINE), selectedModes)

        composeRule.onNodeWithText(onlineTitle).performClick()
        assertEquals(SyncMode.ONLINE, selectedMode)
        assertEquals(listOf(SyncMode.OFFLINE, SyncMode.ONLINE), selectedModes)

        composeRule.onNodeWithText(offlineTitle).performClick()
        assertEquals(SyncMode.OFFLINE, selectedMode)
        assertEquals(listOf(SyncMode.OFFLINE, SyncMode.ONLINE, SyncMode.OFFLINE), selectedModes)
    }
}
