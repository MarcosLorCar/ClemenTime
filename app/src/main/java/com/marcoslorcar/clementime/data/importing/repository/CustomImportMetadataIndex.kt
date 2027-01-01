package com.marcoslorcar.clementime.data.importing.repository

import com.marcoslorcar.clementime.data.importing.model.ImportFile
import com.marcoslorcar.clementime.data.importing.parser.JsonScheduleParser
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
internal data class CustomImportMetadataEntry(
    val title: String,
    val lastModified: Long,
    val length: Long,
) {
    fun matches(fileLength: Long, fileLastModified: Long): Boolean =
        length == fileLength && lastModified == fileLastModified && title.isNotBlank()
}

@Serializable
internal data class CustomImportMetadataIndex(
    val version: Int = CURRENT_VERSION,
    val entries: Map<String, CustomImportMetadataEntry> = emptyMap(),
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}

internal class CustomImportMetadataStore(
    private val json: Json,
    private val parser: JsonScheduleParser,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    private val mutex = Mutex()

    internal data class ReadResult(
        val entries: Map<String, CustomImportMetadataEntry>,
        val needsRewrite: Boolean,
    )

    @Suppress("TooGenericExceptionCaught")
    internal suspend fun listAvailableImportFilesInDir(dir: File): List<ImportFile> =
        withContext(ioDispatcher) {
            if (!dir.exists()) return@withContext emptyList()

            mutex.withLock {
                val jsonFiles = dir.listFiles { _, name -> name.endsWith(".json") && name != INDEX_FILE_NAME }.orEmpty()
                val readResult = readEntriesSync(dir)
                val updatedEntries = LinkedHashMap<String, CustomImportMetadataEntry>(jsonFiles.size)
                val list = ArrayList<ImportFile>(jsonFiles.size)
                var indexDirty = readResult.needsRewrite

                for (file in jsonFiles) {
                    val fileLength = file.length()
                    val fileLastModified = file.lastModified()
                    val cached = readResult.entries[file.name]
                    if (cached != null && cached.matches(fileLength, fileLastModified)) {
                        updatedEntries[file.name] = cached
                        list.add(ImportFile(id = file.name, title = cached.title, fileUri = file.absolutePath))
                    } else {
                        try {
                            val jsonString = file.readText()
                            val title =
                                parser.extractTitle(jsonString).getOrNull()?.takeIf { it.isNotBlank() } ?: file.name
                            updatedEntries[file.name] =
                                CustomImportMetadataEntry(
                                    title = title,
                                    lastModified = fileLastModified,
                                    length = fileLength,
                                )
                            indexDirty = true
                            list.add(ImportFile(id = file.name, title = title, fileUri = file.absolutePath))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (ignore: Exception) {
                            // Skip invalid or unreadable files
                        }
                    }
                }

                if (indexDirty || updatedEntries.keys != readResult.entries.keys) {
                    if (updatedEntries.isNotEmpty() || readResult.entries.isNotEmpty() || readResult.needsRewrite) {
                        writeEntriesSync(dir, updatedEntries)
                    }
                }

                list
            }
        }

    @Suppress("TooGenericExceptionCaught")
    internal suspend fun saveJsonContentInDir(dir: File, jsonString: String): Result<ImportFile> =
        withContext(ioDispatcher) {
            try {
                val schema = parser.parseJson(jsonString).getOrThrow()
                val title = schema.title?.takeIf { it.isNotBlank() } ?: "Custom Import"
                val fileHash = jsonString.sha256()

                val filename = "import_$fileHash.json"
                val destFile = File(dir, filename)
                mutex.withLock {
                    if (!dir.exists()) dir.mkdirs()
                    destFile.writeText(jsonString)

                    val entry =
                        CustomImportMetadataEntry(
                            title = title,
                            lastModified = destFile.lastModified(),
                            length = destFile.length(),
                        )
                    upsertSync(dir, filename, entry)
                }

                Result.success(ImportFile(id = filename, title = title, fileUri = destFile.absolutePath))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    internal suspend fun deleteCustomImportFileInDir(dir: File, filename: String): Boolean =
        withContext(ioDispatcher) {
            if (filename.contains("/") || filename.contains("..") || filename == INDEX_FILE_NAME) {
                return@withContext false
            }
            mutex.withLock {
                val file = File(dir, filename)
                val deleted = file.exists() && file.delete()
                if (deleted) {
                    removeSync(dir, filename)
                }
                deleted
            }
        }

    internal fun readEntriesSync(importsDir: File): ReadResult {
        val indexFile = File(importsDir, INDEX_FILE_NAME)
        if (!indexFile.exists()) {
            return ReadResult(entries = emptyMap(), needsRewrite = false)
        }
        return try {
            val decoded = json.decodeFromString<CustomImportMetadataIndex>(indexFile.readText())
            if (decoded.version != CustomImportMetadataIndex.CURRENT_VERSION) {
                return ReadResult(entries = emptyMap(), needsRewrite = true)
            }
            ReadResult(entries = decoded.entries, needsRewrite = false)
        } catch (ignore: IOException) {
            ReadResult(entries = emptyMap(), needsRewrite = true)
        } catch (ignore: SerializationException) {
            ReadResult(entries = emptyMap(), needsRewrite = true)
        } catch (ignore: IllegalArgumentException) {
            ReadResult(entries = emptyMap(), needsRewrite = true)
        }
    }

    internal fun writeEntriesSync(importsDir: File, entries: Map<String, CustomImportMetadataEntry>) {
        try {
            if (!importsDir.exists()) {
                importsDir.mkdirs()
            }
            val indexFile = File(importsDir, INDEX_FILE_NAME)
            val encoded = json.encodeToString(CustomImportMetadataIndex(entries = entries))
            indexFile.writeText(encoded)
        } catch (ignore: IOException) {
            // Best-effort metadata cache persistence; library load falls back to lightweight title extraction.
        }
    }

    private fun upsertSync(importsDir: File, filename: String, entry: CustomImportMetadataEntry) {
        val existing = readEntriesSync(importsDir).entries
        val updated = LinkedHashMap(existing)
        updated[filename] = entry
        writeEntriesSync(importsDir, updated)
    }

    private fun removeSync(importsDir: File, filename: String) {
        val indexFile = File(importsDir, INDEX_FILE_NAME)
        if (!indexFile.exists()) return
        val readResult = readEntriesSync(importsDir)
        if (filename !in readResult.entries && !readResult.needsRewrite) return
        val updated = LinkedHashMap(readResult.entries)
        updated.remove(filename)
        writeEntriesSync(importsDir, updated)
    }

    companion object {
        const val INDEX_FILE_NAME = "imports_index.json"
    }
}
