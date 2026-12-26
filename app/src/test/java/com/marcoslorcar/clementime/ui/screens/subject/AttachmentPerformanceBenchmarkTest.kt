package com.marcoslorcar.clementime.ui.screens.subject

import androidx.lifecycle.SavedStateHandle
import com.marcoslorcar.clementime.data.AttachedFileItem
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import com.marcoslorcar.clementime.utils.AttachmentInspector
import com.marcoslorcar.clementime.utils.openFileWithSteps
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AttachmentPerformanceBenchmarkTest {

    private val mainDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun twentyAttachments_preReservesMetadataAndTapPreparationOffMainDispatcher() =
        runTest(mainDispatcher.scheduler) {
            val attachmentCount = 20
            val attachments =
                List(attachmentCount) { index ->
                    val isImage = index % 2 == 0
                    val ext = if (isImage) "png" else "pdf"
                    AttachedFileItem(
                        id = "att-$index",
                        name = "attachment_$index.$ext",
                        fileType = if (isImage) "Image" else "PDF",
                        uriString = "content://slow.provider/documents/$index.$ext",
                        fileSizeBytes = (index + 1) * 1024L,
                    )
                }

            val ioDispatcher = QueueingDispatcher()
            val ioInspectionCalls = AtomicInteger(0)

            val asyncInspector =
                object : AttachmentInspector {
                    override suspend fun inspect(fileItem: AttachedFileItem): AttachmentMetadata =
                        withContext(ioDispatcher) {
                            ioInspectionCalls.incrementAndGet()
                            val isImage = fileItem.uriString.endsWith(".png")
                            AttachmentMetadata(
                                isAccessible = true,
                                isImage = isImage,
                                resolvedMimeType = if (isImage) "image/png" else "application/pdf",
                            )
                        }

                    override suspend fun inspectAll(files: List<AttachedFileItem>): Map<String, AttachmentMetadata> =
                        withContext(ioDispatcher) {
                            files.associate { file ->
                                ioInspectionCalls.incrementAndGet()
                                val isImage = file.uriString.endsWith(".png")
                                file.id to
                                    AttachmentMetadata(
                                        isAccessible = true,
                                        isImage = isImage,
                                        resolvedMimeType = if (isImage) "image/png" else "application/pdf",
                                    )
                            }
                        }
                }

            val subject =
                Subject(
                    id = 1L,
                    code = "BENCH",
                    name = "Benchmark Subject",
                    color = 0,
                    isActive = true,
                    attachedFiles = attachments,
                )
            val dao = FakeScheduleDao(initialSubjects = listOf(SubjectWithSlots(subject, emptyList())))
            val viewModel =
                AddEditSubjectViewModel(
                    savedStateHandle = SavedStateHandle(mapOf("subjectId" to 1L)),
                    scheduleDao = dao,
                    settingsRepository = SettingsRepository(context = null),
                    attachmentInspector = asyncInspector,
                )

            // Advancing only Main must NOT run inspector work synchronously.
            mainDispatcher.scheduler.advanceUntilIdle()
            assertEquals(0, ioInspectionCalls.get())
            assertTrue(viewModel.uiState.value.attachmentMetadata.isEmpty())

            // Running queued IO work and delivering results on Main populates all 20 metadata entries.
            ioDispatcher.runPending()
            mainDispatcher.scheduler.advanceUntilIdle()
            assertEquals(attachmentCount, ioInspectionCalls.get())
            assertEquals(attachmentCount, viewModel.uiState.value.attachmentMetadata.size)

            // Reading pre-resolved metadata during composition performs zero additional I/O calls.
            val state = viewModel.uiState.value
            val renderedRows =
                state.attachedFiles.map { file ->
                    val metadata = state.attachmentMetadata[file.id] ?: AttachmentMetadata()
                    metadata.isImage to metadata.isAccessible
                }
            assertEquals(attachmentCount, renderedRows.size)
            assertEquals(attachmentCount, ioInspectionCalls.get())

            // Tapping an attachment dispatches preparation to IO and launches on Main.
            val tapEvents = mutableListOf<String>()
            val tapJob =
                launch(mainDispatcher) {
                    openFileWithSteps(
                        ioDispatcher = ioDispatcher,
                        mainDispatcher = mainDispatcher,
                        prepare = {
                            tapEvents.add("prepare-io")
                            "prepared-intent"
                        },
                        launch = {
                            tapEvents.add("launch-main:$it")
                        },
                    )
                }

            mainDispatcher.scheduler.advanceUntilIdle()
            assertTrue(tapEvents.isEmpty())

            ioDispatcher.runPending()
            assertEquals(listOf("prepare-io"), tapEvents)

            mainDispatcher.scheduler.advanceUntilIdle()
            assertEquals(listOf("prepare-io", "launch-main:prepared-intent"), tapEvents)
            tapJob.join()
        }

    @Test
    fun openFileWithSteps_executesPreparationOffCallerThread() {
        val callerThreadId = Thread.currentThread().id
        val prepareThreadId = AtomicLong(-1L)
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "attachment-io-test-thread")
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()

        try {
            var launchExecuted = false
            runBlocking {
                openFileWithSteps(
                    ioDispatcher = ioDispatcher,
                    mainDispatcher = Dispatchers.Unconfined,
                    prepare = {
                        prepareThreadId.set(Thread.currentThread().id)
                        "prepared-intent"
                    },
                    launch = {
                        launchExecuted = true
                    },
                )
            }

            assertTrue("Expected launch step to execute", launchExecuted)
            assertNotEquals("Preparation must run off the caller thread", callerThreadId, prepareThreadId.get())
        } finally {
            ioExecutor.shutdownNow()
        }
    }

    private class QueueingDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queue.addLast(block)
        }

        fun runPending() {
            while (queue.isNotEmpty()) {
                queue.removeFirst().run()
            }
        }
    }
}
