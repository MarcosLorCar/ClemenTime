package com.marcoslorcar.clementime.ui.screens.scheduleimport

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.ui.theme.ClemenTimeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImportSearchControlsTest {

    @get:Rule val composeRule = createComposeRule()

    private fun getString(resId: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(resId)

    @Test
    fun searchToggleButton_togglesDescriptionAndClearsQueryOnlyWhenClosing() {
        var isVisible by mutableStateOf(false)
        var clearCalls = 0
        val openDesc = getString(R.string.content_description_search_schedules)
        val closeDesc = getString(R.string.content_description_close_search)

        composeRule.setContent {
            ClemenTimeTheme {
                ImportSearchToggleButton(
                    isSearchVisible = isVisible,
                    onVisibleChange = { isVisible = it },
                    onClearQuery = { clearCalls++ },
                    searchContentDescriptionRes = R.string.content_description_search_schedules,
                )
            }
        }

        composeRule.onNodeWithContentDescription(openDesc).assertIsDisplayed().performClick()
        assertEquals(true, isVisible)
        assertEquals(0, clearCalls)

        composeRule.onNodeWithContentDescription(closeDesc).assertIsDisplayed().performClick()
        assertEquals(false, isVisible)
        assertEquals(1, clearCalls)
        composeRule.onNodeWithContentDescription(openDesc).assertIsDisplayed()
    }

    @Test
    fun expandableSearchBar_showsPlaceholderAndConditionalClearButton() {
        var isVisible by mutableStateOf(false)
        var query by mutableStateOf("")
        val placeholder = getString(R.string.search_subjects_placeholder)
        val clearDesc = getString(R.string.content_description_clear_search)

        composeRule.setContent {
            ClemenTimeTheme {
                ImportExpandableSearchBar(
                    visible = isVisible,
                    query = query,
                    onQueryChange = { query = it },
                    placeholderRes = R.string.search_subjects_placeholder,
                )
            }
        }

        composeRule.onNodeWithText(placeholder).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(clearDesc).assertDoesNotExist()

        isVisible = true
        composeRule.waitForIdle()

        composeRule.onNodeWithText(placeholder).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(clearDesc).assertDoesNotExist()

        composeRule.onNodeWithText(placeholder).performTextInput("Algorithms")
        assertEquals("Algorithms", query)

        composeRule.onNodeWithContentDescription(clearDesc).assertIsDisplayed().performClick()
        assertEquals("", query)
        composeRule.onNodeWithContentDescription(clearDesc).assertDoesNotExist()
    }
}
