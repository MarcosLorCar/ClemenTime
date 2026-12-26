package com.marcoslorcar.clementime.utils

import android.content.Context
import com.marcoslorcar.clementime.data.AttachedFileItem
import com.marcoslorcar.clementime.ui.screens.subject.AttachmentMetadata
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

interface AttachmentInspector {
    suspend fun inspect(fileItem: AttachedFileItem): AttachmentMetadata

    suspend fun inspectAll(files: List<AttachedFileItem>): Map<String, AttachmentMetadata> = files.associate {
        it.id to inspect(it)
    }
}

class DefaultAttachmentInspector(
    private val context: Context?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val inspectAction: (Context, AttachedFileItem) -> AttachmentMetadata = ::inspectAttachmentWithContext,
) : AttachmentInspector {

    override suspend fun inspect(fileItem: AttachedFileItem): AttachmentMetadata {
        val ctx = context ?: return AttachmentMetadata()
        return withContext(ioDispatcher) {
            inspectAction(ctx, fileItem)
        }
    }

    override suspend fun inspectAll(files: List<AttachedFileItem>): Map<String, AttachmentMetadata> {
        if (files.isEmpty()) return emptyMap()
        val ctx = context ?: return files.associate { it.id to AttachmentMetadata() }
        return withContext(ioDispatcher) {
            buildMap(files.size) {
                for (file in files) {
                    currentCoroutineContext().ensureActive()
                    put(file.id, inspectAction(ctx, file))
                }
            }
        }
    }
}

internal fun inspectAttachment(
    uriString: String,
    isAccessibleCheck: () -> Boolean,
    resolveMimeType: () -> String?,
): AttachmentMetadata {
    if (!isAccessibleCheck()) {
        return AttachmentMetadata(isAccessible = false)
    }
    val resolvedMimeType = runCatching { resolveMimeType() }.getOrNull()
    val image = isImageMimeOrExtension(resolvedMimeType, uriString)
    return AttachmentMetadata(
        isAccessible = true,
        isImage = image,
        resolvedMimeType = resolvedMimeType,
    )
}

internal fun inspectAttachmentWithContext(
    context: Context,
    fileItem: AttachedFileItem,
): AttachmentMetadata =
    inspectAttachment(
        uriString = fileItem.uriString,
        isAccessibleCheck = { isUriAccessible(context, fileItem.uriString) },
        resolveMimeType = { resolveAttachmentMimeType(context, fileItem) },
    )
