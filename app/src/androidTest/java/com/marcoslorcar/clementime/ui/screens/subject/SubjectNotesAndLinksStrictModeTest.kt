package com.marcoslorcar.clementime.ui.screens.subject

import android.os.StrictMode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.marcoslorcar.clementime.data.AttachedFileItem
import com.marcoslorcar.clementime.ui.theme.ClemenTimeTheme
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SubjectNotesAndLinksStrictModeTest {

    @get:Rule val composeRule = createComposeRule()

    @Test
    fun subjectNotesAndLinksCard_composesAndHandlesOverlappingTapsWithoutMainThreadIo() {
        val attachments =
            List(20) { index ->
                AttachedFileItem(
                    id = "strict-$index",
                    name = "Document_$index.pdf",
                    fileType = "PDF",
                    uriString = "/nonexistent/strict/path/Document_$index.pdf",
                    fileSizeBytes = 1024L * (index + 1),
                )
            }
        val metadata = attachments.associate { file ->
            file.id to
                AttachmentMetadata(
                    isAccessible = true,
                    isImage = false,
                    resolvedMimeType = "application/pdf",
                )
        }
        val openCalls = AtomicInteger(0)
        val openGate = CompletableDeferred<Unit>()

        val previousPolicy = StrictMode.getThreadPolicy()
        try {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .detectCustomSlowCalls()
                    .penaltyDeath()
                    .build()
            )

            composeRule.setContent {
                ClemenTimeTheme {
                    SubjectNotesAndLinksCard(
                        notesText = "Review notes",
                        attachedFiles = attachments,
                        attachmentMetadata = metadata,
                        onUpdateNotesText = {},
                        onRemoveAttachedFile = {},
                        onAddFileClick = {},
                        onOpenAttachedFile = {
                            openCalls.incrementAndGet()
                            openGate.await()
                        },
                    )
                }
            }

            composeRule.waitForIdle()

            // Duplicate overlapping taps on the same row while open is in flight must be guarded.
            composeRule.onNodeWithText("Document_0.pdf").performClick()
            composeRule.onNodeWithText("Document_0.pdf").performClick()
            composeRule.waitForIdle()
            assertEquals(1, openCalls.get())

            openGate.complete(Unit)
            composeRule.waitForIdle()
        } finally {
            StrictMode.setThreadPolicy(previousPolicy)
        }
    }
}
