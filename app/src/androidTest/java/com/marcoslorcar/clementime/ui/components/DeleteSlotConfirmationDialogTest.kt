package com.marcoslorcar.clementime.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.ui.theme.ClemenTimeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeleteSlotConfirmationDialogTest {

    @get:Rule val composeRule = createComposeRule()

    private fun getString(resId: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(resId)

    @Test
    fun dialog_displaysTitleBodyAndActionButtons() {
        val title = getString(R.string.delete_slot_label)
        val body = getString(R.string.delete_slot_confirmation)
        val confirm = getString(R.string.delete_subject_confirm)
        val cancel = getString(R.string.cancel)

        composeRule.setContent {
            ClemenTimeTheme {
                DeleteSlotConfirmationDialog(
                    onConfirm = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithText(title).assertIsDisplayed()
        composeRule.onNodeWithText(body).assertIsDisplayed()
        composeRule.onNodeWithText(confirm).assertIsDisplayed()
        composeRule.onNodeWithText(cancel).assertIsDisplayed()
    }

    @Test
    fun dialog_confirmClickInvokesOnConfirmOnly() {
        var confirmCalls = 0
        var dismissCalls = 0
        val confirm = getString(R.string.delete_subject_confirm)

        composeRule.setContent {
            ClemenTimeTheme {
                DeleteSlotConfirmationDialog(
                    onConfirm = { confirmCalls++ },
                    onDismiss = { dismissCalls++ },
                )
            }
        }

        composeRule.onNodeWithText(confirm).performClick()

        assertEquals(1, confirmCalls)
        assertEquals(0, dismissCalls)
    }

    @Test
    fun dialog_cancelClickInvokesOnDismissOnly() {
        var confirmCalls = 0
        var dismissCalls = 0
        val cancel = getString(R.string.cancel)

        composeRule.setContent {
            ClemenTimeTheme {
                DeleteSlotConfirmationDialog(
                    onConfirm = { confirmCalls++ },
                    onDismiss = { dismissCalls++ },
                )
            }
        }

        composeRule.onNodeWithText(cancel).performClick()

        assertEquals(0, confirmCalls)
        assertEquals(1, dismissCalls)
    }

    @Test
    fun dialog_backPressInvokesOnDismissRequestOnly() {
        var showDialog by mutableStateOf(true)
        var confirmCalls = 0
        var dismissCalls = 0
        val title = getString(R.string.delete_slot_label)

        composeRule.setContent {
            ClemenTimeTheme {
                if (showDialog) {
                    DeleteSlotConfirmationDialog(
                        onConfirm = { confirmCalls++ },
                        onDismiss = {
                            dismissCalls++
                            showDialog = false
                        },
                    )
                }
            }
        }

        composeRule.onNodeWithText(title).assertIsDisplayed()

        Espresso.pressBack()
        composeRule.waitForIdle()

        assertEquals(0, confirmCalls)
        assertEquals(1, dismissCalls)
        composeRule.onNodeWithText(title).assertDoesNotExist()
    }
}
