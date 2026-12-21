package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.*

// team-protocol/library-folders-v1.ts and storage-v1.ts
private fun JsonObject.validateFolders() = apply {
    count("revision")
    record("placement")
    rows("folders").forEach { it.checked().checked(key = "agentId").string("name") }
}

internal data class Library(val agents: List<JsonObject>, val folders: List<JsonObject>,
    val placement: JsonObject, val files: List<JsonObject>, val truncated: Boolean)

internal suspend fun Editors.library(): Library = coroutineScope {
    val bots = async { agents() }
    val index = async { if (has("library-folders-v1")) folders().validateFolders() else null }
    val usage = storage()
    val files = usage.rows("files").onEach {
        it.checked().string("name")
        it.count("size")
        it.string("status")
        it.flag("deletable")
    }
    val snapshot = index.await()
    Library(bots.await(), snapshot?.rows("folders").orEmpty(), snapshot?.record("placement") ?: emptyBody,
        files, usage.flag("truncated"))
}

private suspend fun Editors.libraryAction(body: JsonObject) {
    need("storage-v1")
    post("library-folders-v1", "library-folders/actions", body, write = true).obj().validateFolders()
}

internal suspend fun Editors.createLibraryFolder(agent: String, name: String, parent: String?) {
    require(name.trim().length in 1..80)
    libraryAction(buildJsonObject {
        put("type", "create")
        put("id", operationId())
        put("agentId", segment(agent))
        put("name", name.trim())
        parent?.let { put("parentId", segment(it)) }
    })
}

internal suspend fun Editors.deleteLibraryFolder(folder: String) = libraryAction(buildJsonObject {
    put("type", "delete")
    put("folderId", segment(folder))
})

internal suspend fun Editors.moveLibraryFolder(folder: String, parent: String?) = libraryAction(buildJsonObject {
    put("type", "move")
    put("folderId", segment(folder))
    put("parentId", parent?.let(::segment))
    put("beforeFolderId", JsonNull)
})

internal suspend fun Editors.placeLibraryFile(file: String, folder: String?) = libraryAction(buildJsonObject {
    require(file.length in 1..128)
    put("type", "place")
    putJsonArray("fileIds") { add(file) }
    put("folderId", folder?.let(::segment))
})

internal suspend fun Editors.deleteLibraryFile(file: String) {
    require(file.length in 1..128)
    post("storage-v1", "storage/delete-file", buildJsonObject { put("fileId", file) }, write = true).obj()
}
