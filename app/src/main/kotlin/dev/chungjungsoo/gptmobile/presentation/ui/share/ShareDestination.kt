package dev.chungjungsoo.gptmobile.presentation.ui.share

import dev.chungjungsoo.gptmobile.data.database.entity.ChatRoomV2
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.model.AstraDocuments
import dev.chungjungsoo.gptmobile.presentation.ui.chat.ChatAttachmentDraft
import dev.chungjungsoo.gptmobile.presentation.ui.chat.documentBudget
import java.io.File

internal val shareDirectoryId = Regex("[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}")

internal fun sweepShares(root: File, retained: Set<String>) {
    root.listFiles()?.forEach { directory ->
        if (directory.isDirectory && shareDirectoryId.matches(directory.name) && directory.name !in retained) {
            directory.deleteRecursively()
        }
    }
}

internal fun shareProfiles(profiles: List<PlatformV2>, document: Boolean): List<PlatformV2> =
    profiles.filter { it.enabled && (!document || AstraDocuments.supports(it)) }

internal fun canShareTo(ids: List<String>, profiles: List<PlatformV2>): Boolean =
    ids.isNotEmpty() && ids.all { id -> profiles.any { it.uid == id } }

internal fun recentShares(chats: List<ChatRoomV2>, currentId: Int?): List<ChatRoomV2> = chats
    .filter { it.id > 0 && it.id != currentId }
    .sortedByDescending { it.updatedAt }
    .take(10)

internal fun appendShare(original: String, incoming: String): String = when {
    incoming.isEmpty() -> original
    original.isEmpty() || original.endsWith('\n') -> original + incoming
    else -> "$original\n$incoming"
}

// Check both the effective attachment budget and the original files. The ordinary
// composer still prepares images and validates the full request on Send.
internal fun fitsDraft(current: List<ChatAttachmentDraft>, incomingBytes: Long): Boolean {
    if (incomingBytes !in 1L..documentBudget(current)) return false
    var remaining = AstraDocuments.MAX_BYTES - incomingBytes
    for (item in current) {
        val size = File(item.sourceFilePath).length()
        if (size !in 1L..remaining) return false
        remaining -= size
    }
    return true
}
