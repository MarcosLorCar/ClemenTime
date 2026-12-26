package com.marcoslorcar.clementime.utils

import com.marcoslorcar.clementime.data.AttachedFileItem
import com.marcoslorcar.clementime.data.Converters
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileUtilsTest {

    @Test
    fun getFriendlyFileType_identifiesCommonExtensions() {
        assertEquals("PDF", getFriendlyFileType("syllabus.pdf"))
        assertEquals("PDF", getFriendlyFileType("SYLLABUS.PDF"))
        assertEquals("Word", getFriendlyFileType("essay.docx"))
        assertEquals("Word", getFriendlyFileType("doc.odt"))
        assertEquals("Excel", getFriendlyFileType("data.xlsx"))
        assertEquals("Excel", getFriendlyFileType("grades.csv"))
        assertEquals("PowerPoint", getFriendlyFileType("slides.pptx"))
        assertEquals("Image", getFriendlyFileType("diagram.png"))
        assertEquals("Image", getFriendlyFileType("photo.jpg"))
        assertEquals("Image", getFriendlyFileType("vector.svg"))
        assertEquals("Archive", getFriendlyFileType("source.zip"))
        assertEquals("Archive", getFriendlyFileType("backup.tar.gz"))
        assertEquals("Text", getFriendlyFileType("notes.txt"))
        assertEquals("Text", getFriendlyFileType("README.md"))
        assertEquals("Code", getFriendlyFileType("Solution.kt"))
        assertEquals("Code", getFriendlyFileType("Main.java"))
        assertEquals("Code", getFriendlyFileType("script.py"))
        assertEquals("Code", getFriendlyFileType("index.html"))
        assertEquals("File", getFriendlyFileType("unknown_extension_file.xyz"))
    }

    @Test
    fun formatFileSize_formatsCorrectly() {
        assertNull(formatFileSize(null))
        assertNull(formatFileSize(0L))
        assertNull(formatFileSize(-100L))

        assertEquals("500 B", formatFileSize(500L))
        assertEquals("1.0 KB", formatFileSize(1024L))
        assertEquals("2.5 KB", formatFileSize(2560L))
        assertEquals("1.0 MB", formatFileSize(1024L * 1024L))
        assertEquals("15.5 MB", formatFileSize((15.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun attachedFileItem_serializationBackwardsCompatibility() {
        val converters = Converters()

        // Legacy JSON without fileSizeBytes
        val legacyJson = """[{"id":"test-1","name":"legacy.pdf","fileType":"PDF","uriString":"content://media/1"}]"""
        val deserialized = converters.toAttachedFiles(legacyJson)

        assertNotNull(deserialized)
        assertEquals(1, deserialized!!.size)
        assertEquals("test-1", deserialized[0].id)
        assertEquals("legacy.pdf", deserialized[0].name)
        assertEquals("PDF", deserialized[0].fileType)
        assertEquals("content://media/1", deserialized[0].uriString)
        assertNull(deserialized[0].fileSizeBytes)

        // New item with fileSizeBytes
        val newItem =
            AttachedFileItem(
                id = "test-2",
                name = "copied.pdf",
                fileType = "PDF",
                uriString = "/data/user/0/com.marcoslorcar.clementime/files/attachments/copied.pdf",
                fileSizeBytes = 2048L,
            )
        val json = converters.fromAttachedFiles(listOf(newItem))
        val reDeserialized = converters.toAttachedFiles(json)

        assertNotNull(reDeserialized)
        assertEquals(1, reDeserialized!!.size)
        assertEquals(2048L, reDeserialized[0].fileSizeBytes)
        assertEquals("copied.pdf", reDeserialized[0].name)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun openFileWithSteps_preparesOnIoDispatcherAndLaunchesOnMainDispatcher() = runTest {
        val ioDispatcher = QueueingDispatcher()
        val mainDispatcher = StandardTestDispatcher(testScheduler)
        val events = mutableListOf<String>()

        val job =
            launch(mainDispatcher) {
                openFileWithSteps(
                    ioDispatcher = ioDispatcher,
                    mainDispatcher = mainDispatcher,
                    prepare = {
                        events.add("prepare")
                        "ready-intent"
                    },
                    launch = { prepared ->
                        events.add("launch:$prepared")
                    },
                )
            }

        // Advancing only Main must NOT run preparation (catches synchronous main-thread regressions).
        testScheduler.advanceUntilIdle()
        assertTrue(events.isEmpty())

        // Running queued IO work executes preparation, while launch waits for Main dispatcher.
        ioDispatcher.runPending()
        assertEquals(listOf("prepare"), events)

        // Advancing Main executes the launch step with the prepared result.
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("prepare", "launch:ready-intent"), events)
        job.join()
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

    @Test
    fun resolveContentMimeType_fallsBackToExtensionWhenProviderTypeIsMissingOrGeneric() {
        val lookup: (String) -> String? = { ext ->
            when (ext) {
                "pdf" -> "application/pdf"
                "png" -> "image/png"
                else -> null
            }
        }

        assertEquals("application/pdf", resolveContentMimeType("application/pdf", "notes.bin", lookup))
        assertEquals("application/pdf", resolveContentMimeType(null, "syllabus.pdf", lookup))
        assertEquals("application/pdf", resolveContentMimeType("", "syllabus.pdf", lookup))
        assertEquals("image/png", resolveContentMimeType("*/*", "diagram.PNG", lookup))
        assertEquals("image/png", resolveContentMimeType("application/octet-stream", "diagram.png", lookup))
        assertEquals("*/*", resolveContentMimeType("application/octet-stream", "archive.unknown", lookup))
    }

    @Test
    fun isImageMimeOrExtension_detectsImagesAndRejectsNonImages() {
        assertTrue(isImageMimeOrExtension("image/png", "content://media/1"))
        assertTrue(isImageMimeOrExtension("image/jpeg", "content://media/2"))
        assertTrue(isImageMimeOrExtension(null, "/attachments/photo.jpg"))
        assertTrue(isImageMimeOrExtension(null, "/attachments/diagram.WEBP"))
        assertTrue(isImageMimeOrExtension("application/octet-stream", "/attachments/vector.svg"))

        assertFalse(isImageMimeOrExtension("application/pdf", "/attachments/syllabus.pdf"))
        assertFalse(isImageMimeOrExtension(null, "/attachments/notes.txt"))
        assertFalse(isImageMimeOrExtension("text/plain", "content://media/3"))
    }

    @Test
    fun inspectAttachment_returnsEarlyWhenInaccessibleWithoutResolvingMime() {
        var mimeLookupCalled = false
        val metadata =
            inspectAttachment(
                uriString = "content://revoked.provider/image.png",
                isAccessibleCheck = { false },
                resolveMimeType = {
                    mimeLookupCalled = true
                    throw SecurityException("Permission revoked")
                },
            )

        assertFalse(mimeLookupCalled)
        assertFalse(metadata.isAccessible)
        assertFalse(metadata.isImage)
        assertNull(metadata.resolvedMimeType)
    }

    @Test
    fun inspectAttachment_catchesMimeResolutionSecurityExceptionAndDerivesImageFromExtension() {
        val metadata =
            inspectAttachment(
                uriString = "content://provider/photo.png",
                isAccessibleCheck = { true },
                resolveMimeType = { throw SecurityException("Provider error") },
            )

        assertTrue(metadata.isAccessible)
        assertTrue(metadata.isImage)
        assertNull(metadata.resolvedMimeType)
    }

    @Test
    fun inspectAttachment_derivesIsImageFromSingleMimeResolution() {
        var mimeLookupCount = 0
        val metadata =
            inspectAttachment(
                uriString = "content://media/external/images/42",
                isAccessibleCheck = { true },
                resolveMimeType = {
                    mimeLookupCount += 1
                    "image/webp"
                },
            )

        assertEquals(1, mimeLookupCount)
        assertTrue(metadata.isAccessible)
        assertTrue(metadata.isImage)
        assertEquals("image/webp", metadata.resolvedMimeType)
    }
}
