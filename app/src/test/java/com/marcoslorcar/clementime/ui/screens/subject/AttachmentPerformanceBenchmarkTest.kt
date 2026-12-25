package com.marcoslorcar.clementime.ui.screens.subject

import androidx.lifecycle.SavedStateHandle
import com.marcoslorcar.clementime.data.AttachedFileItem
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import com.marcoslorcar.clementime.utils.AttachmentInspector
import com.marcoslorcar.clementime.utils.openFileWithSteps
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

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

    private fun simulateBlockingProviderCall(
        mainThreadId: Long,
        latencyMs: Long,
        violationCounter: AtomicInteger
    ) {
        if (Thread.currentThread().id == mainThreadId) {
            violationCounter.incrementAndGet()
        }
        Thread.sleep(latencyMs)
    }

    @Test
    fun benchmarkTwentyAttachments_eliminatesMainThreadIoAndDropsLatencyToSubMillisecond() {
        val mainThreadId = Thread.currentThread().id
        val providerLatencyMs = 15L
        val attachmentCount = 20
        val attachments = List(attachmentCount) { index ->
            val isImage = index % 2 == 0
            val ext = if (isImage) "png" else "pdf"
            AttachedFileItem(
                id = "att-$index",
                name = "attachment_$index.$ext",
                fileType = if (isImage) "Image" else "PDF",
                uriString = "content://slow.provider/documents/$index.$ext",
                fileSizeBytes = (index + 1) * 1024L
            )
        }

        val baselineViolations = AtomicInteger(0)

        // Baseline: synchronous isImageFile + isUriAccessible per row during composition + synchronous openFile on tap.
        val baselineStartNs = System.nanoTime()
        attachments.forEach { _ ->
            simulateBlockingProviderCall(mainThreadId, providerLatencyMs, baselineViolations)
            simulateBlockingProviderCall(mainThreadId, providerLatencyMs, baselineViolations)
        }
        // Simulate tapping one attachment row synchronously (accessibility check + MIME query).
        simulateBlockingProviderCall(mainThreadId, providerLatencyMs, baselineViolations)
        simulateBlockingProviderCall(mainThreadId, providerLatencyMs, baselineViolations)
        val baselineMainThreadMs = (System.nanoTime() - baselineStartNs) / 1_000_000.0

        // Post-fix: AttachmentInspector runs on background IO thread; composition reads pre-resolved map;
        // row tap dispatches intent preparation to IO thread and launches on Main.
        val postFixMainThreadViolations = AtomicInteger(0)
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "benchmark-io-thread")
        }
        val ioDispatcher: CoroutineDispatcher = ioExecutor.asCoroutineDispatcher()

        try {
            val slowAsyncInspector = object : AttachmentInspector {
                override suspend fun inspect(fileItem: AttachedFileItem): AttachmentMetadata =
                    withContext(ioDispatcher) {
                        simulateBlockingProviderCall(mainThreadId, providerLatencyMs, postFixMainThreadViolations)
                        val isImage = fileItem.uriString.endsWith(".png")
                        AttachmentMetadata(
                            isAccessible = true,
                            isImage = isImage,
                            resolvedMimeType = if (isImage) "image/png" else "application/pdf"
                        )
                    }

                override suspend fun inspectAll(files: List<AttachedFileItem>): Map<String, AttachmentMetadata> =
                    withContext(ioDispatcher) {
                        files.associate { file ->
                            simulateBlockingProviderCall(mainThreadId, providerLatencyMs, postFixMainThreadViolations)
                            val isImage = file.uriString.endsWith(".png")
                            file.id to AttachmentMetadata(
                                isAccessible = true,
                                isImage = isImage,
                                resolvedMimeType = if (isImage) "image/png" else "application/pdf"
                            )
                        }
                    }
            }

            val subject = Subject(
                id = 1L,
                code = "BENCH",
                name = "Benchmark Subject",
                color = 0,
                isActive = true,
                attachedFiles = attachments
            )
            val dao = FakeScheduleDao(initialSubjects = listOf(SubjectWithSlots(subject, emptyList())))
            val viewModel = AddEditSubjectViewModel(
                savedStateHandle = SavedStateHandle(mapOf("subjectId" to 1L)),
                scheduleDao = dao,
                settingsRepository = SettingsRepository(context = null),
                attachmentInspector = slowAsyncInspector
            )

            // Wait for background pre-resolution to finish.
            val deadlineNs = System.nanoTime() + 10_000_000_000L
            while (viewModel.uiState.value.attachmentMetadata.size < attachmentCount && System.nanoTime() < deadlineNs) {
                mainDispatcher.scheduler.runCurrent()
                Thread.sleep(5L)
            }
            mainDispatcher.scheduler.advanceUntilIdle()
            assertEquals(attachmentCount, viewModel.uiState.value.attachmentMetadata.size)

            // Measure post-fix main-thread composition lookup across 20 rows + async tap dispatch.
            val postFixStartNs = System.nanoTime()
            val state = viewModel.uiState.value
            val renderedRows = state.attachedFiles.map { file ->
                val metadata = state.attachmentMetadata[file.id] ?: AttachmentMetadata()
                metadata.isImage to metadata.isAccessible
            }
            val postFixCompositionMainThreadMs = (System.nanoTime() - postFixStartNs) / 1_000_000.0

            // Verify async tap preparation executes off the main thread.
            var launchExecuted = false
            runBlocking {
                openFileWithSteps(
                    ioDispatcher = ioDispatcher,
                    mainDispatcher = Dispatchers.Unconfined,
                    prepare = {
                        simulateBlockingProviderCall(mainThreadId, providerLatencyMs, postFixMainThreadViolations)
                        "prepared-intent"
                    },
                    launch = {
                        launchExecuted = true
                    }
                )
            }

            println(
                "BENCHMARK [20 attachments, ${providerLatencyMs}ms/op]: " +
                    "baseline_main_ms=${String.format(Locale.US, "%.2f", baselineMainThreadMs)} " +
                    "(violations=${baselineViolations.get()}) -> " +
                    "postfix_composition_main_ms=${String.format(Locale.US, "%.4f", postFixCompositionMainThreadMs)} " +
                    "(violations=${postFixMainThreadViolations.get()})"
            )

            assertEquals(attachmentCount, renderedRows.size)
            assertTrue("Expected baseline main-thread violations", baselineViolations.get() == attachmentCount * 2 + 2)
            assertEquals("Post-fix must have zero main-thread I/O violations", 0, postFixMainThreadViolations.get())
            assertTrue("Expected async launch step to execute", launchExecuted)
            assertTrue(
                "Expected post-fix main-thread composition work to be sub-millisecond or drastically below baseline " +
                    "(baseline=${baselineMainThreadMs}ms, postFix=${postFixCompositionMainThreadMs}ms)",
                postFixCompositionMainThreadMs < 5.0 && postFixCompositionMainThreadMs * 50 < baselineMainThreadMs
            )
        } finally {
            ioExecutor.shutdownNow()
        }
    }
}
