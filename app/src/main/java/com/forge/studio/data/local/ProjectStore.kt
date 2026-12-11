package com.forge.studio.data.local

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.forge.studio.data.templates.CloudEngineTemplates
import com.forge.studio.domain.model.AttachmentKind
import com.forge.studio.domain.model.ForgeProject
import com.forge.studio.domain.model.MediaAttachment
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

interface RenderStorage {
    fun getRenderDirectory(jobId: String): File

    fun getRenderDirectory(missionId: String, runId: Long?, jobId: String): File =
        getRenderDirectory(jobId)
}

class ProjectStore(private val context: Context) : RenderStorage {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val projectsDir: File = File(context.filesDir, "projects").apply { mkdirs() }
    private val assetsDir: File = File(context.filesDir, "assets").apply { mkdirs() }
    private val rendersDir: File = File(context.filesDir, "renders").apply { mkdirs() }

    fun loadAllProjects(): List<ForgeProject> {
        val loaded = projectsDir.listFiles { f -> f.extension == "json" }
            ?.sortedByDescending { it.lastModified() }
            ?.mapNotNull { file ->
                runCatching { json.decodeFromString<ForgeProject>(file.readText()) }.getOrNull()
            }
            .orEmpty()

        return if (loaded.isEmpty()) {
            val defaultProject = CloudEngineTemplates.createStarterProject("Forge Launch Reel")
            saveProject(defaultProject)
            listOf(defaultProject)
        } else {
            loaded
        }
    }

    fun saveProject(project: ForgeProject) {
        val updated = project.copy(updatedAtMs = System.currentTimeMillis())
        val outFile = File(projectsDir, "${updated.id}.json")
        outFile.writeText(json.encodeToString(updated))
    }

    fun deleteProject(projectId: String) {
        File(projectsDir, "$projectId.json").delete()
        File(assetsDir, projectId).deleteRecursively()
    }

    fun deleteProject(project: ForgeProject) {
        deleteProject(project.id)
        File(rendersDir, "mission_${sanitizePathSegment(project.id)}").deleteRecursively()
        val rendersCanonical = runCatching { rendersDir.canonicalFile }.getOrNull()
        project.renderJobs.forEach { job ->
            File(rendersDir, sanitizePathSegment(job.jobId)).deleteRecursively()
            job.localVideoPath?.let { videoPath ->
                val parent = runCatching { File(videoPath).parentFile?.canonicalFile }.getOrNull()
                if (parent != null && rendersCanonical != null && parent.canonicalPath.startsWith(rendersCanonical.canonicalPath)) {
                    parent.deleteRecursively()
                }
            }
        }
        project.activeVideoPath?.let { videoPath ->
            val parent = runCatching { File(videoPath).parentFile?.canonicalFile }.getOrNull()
            if (parent != null && rendersCanonical != null && parent.parentFile == rendersCanonical) {
                parent.deleteRecursively()
            }
        }
    }

    override fun getRenderDirectory(jobId: String): File {
        return File(rendersDir, sanitizePathSegment(jobId)).apply { mkdirs() }
    }

    override fun getRenderDirectory(missionId: String, runId: Long?, jobId: String): File {
        val safeMission = sanitizePathSegment(missionId).ifBlank { "default" }
        val runPart = runId?.let { "run_$it" } ?: "run_pending"
        val safeJob = sanitizePathSegment(jobId).ifBlank { "job" }
        val missionDir = File(rendersDir, "mission_$safeMission")
        return File(missionDir, "${runPart}_$safeJob").apply { mkdirs() }
    }

    private fun sanitizePathSegment(raw: String): String =
        raw.trim().replace(Regex("[^A-Za-z0-9._-]"), "_")

    fun importAttachment(projectId: String, uri: Uri): MediaAttachment? {
        val resolver = context.contentResolver
        val mimeType = resolver.getType(uri) ?: "application/octet-stream"
        val displayName = queryDisplayName(uri)
            ?: "clip_${UUID.randomUUID().toString().take(6)}.mp4"
        val sanitized = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")

        val projectAssetDir = File(assetsDir, projectId).apply { mkdirs() }
        val destFile = File(projectAssetDir, sanitized)

        resolver.openInputStream(uri)?.use { input ->
            destFile.outputStream().use { output ->
                input.copyTo(output)
            }
        } ?: return null

        val kind = when {
            mimeType.startsWith("video/") || sanitized.endsWith(".mp4") || sanitized.endsWith(".mov") ->
                AttachmentKind.VIDEO
            mimeType.startsWith("audio/") || sanitized.endsWith(".mp3") || sanitized.endsWith(".wav") ->
                AttachmentKind.AUDIO
            else -> AttachmentKind.IMAGE
        }

        return MediaAttachment(
            displayName = sanitized,
            repoRelativePath = "public/staging/$sanitized",
            localFilePath = destFile.absolutePath,
            mimeType = mimeType,
            kind = kind,
            sizeBytes = destFile.length()
        )
    }

    private fun queryDisplayName(uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx)
                }
            }
        return uri.lastPathSegment
    }
}
