package com.forge.studio.data.local

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.forge.studio.data.templates.BuiltInSkills
import com.forge.studio.domain.model.AgentSkillPack
import com.forge.studio.domain.model.BrandKit
import com.forge.studio.domain.model.SkillFileEntry
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.zip.ZipInputStream

class SkillVaultRepository(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val vaultDir = File(context.filesDir, "skill_vault").apply { mkdirs() }
    private val skillsFile = File(vaultDir, "skills.json")
    private val brandsFile = File(vaultDir, "brands.json")

    fun loadSkills(): List<AgentSkillPack> {
        if (!skillsFile.exists()) {
            val seeded = BuiltInSkills.preSeededSkills()
            saveSkills(seeded)
            return seeded
        }
        val parsed = runCatching {
            json.decodeFromString<List<AgentSkillPack>>(skillsFile.readText())
        }.getOrNull().orEmpty()

        return if (parsed.isEmpty()) {
            val seeded = BuiltInSkills.preSeededSkills()
            saveSkills(seeded)
            seeded
        } else {
            parsed
        }
    }

    fun saveSkills(skills: List<AgentSkillPack>) {
        skillsFile.writeText(json.encodeToString(skills))
    }

    fun loadBrandKits(): List<BrandKit> {
        if (!brandsFile.exists()) {
            val defaults = BuiltInSkills.defaultBrandKits()
            saveBrandKits(defaults)
            return defaults
        }
        val parsed = runCatching {
            json.decodeFromString<List<BrandKit>>(brandsFile.readText())
        }.getOrNull().orEmpty()
        return if (parsed.isEmpty()) {
            val defaults = BuiltInSkills.defaultBrandKits()
            saveBrandKits(defaults)
            defaults
        } else {
            parsed
        }
    }

    fun saveBrandKits(kits: List<BrandKit>) {
        brandsFile.writeText(json.encodeToString(kits))
    }

    /**
     * Imports `.skill` / `.zip` archives via ZipInputStream (preserving SKILL.md + scripts/templates/references/assets)
     * OR bundles multiple individual `.md`, `.py`, `.sh`, `.tsx`, `.json`, `.ttf`, `.mp3` documents into a skill pack.
     */
    fun importDocuments(uris: List<Uri>, targetSkillName: String? = null): Result<List<AgentSkillPack>> {
        return runCatching {
            require(uris.isNotEmpty()) { "No files selected." }
            val importedPacks = mutableListOf<AgentSkillPack>()
            val looseFiles = mutableListOf<SkillFileEntry>()
            var detectedSkillSlug: String? = null

            for (uri in uris) {
                val fileName = queryDisplayName(uri) ?: "imported_file"
                val lower = fileName.lowercase()
                if (lower.endsWith(".zip") || lower.endsWith(".skill")) {
                    val zipPacks = parseZipArchive(uri, fileName)
                    importedPacks += zipPacks
                } else {
                    val bytes = readUriBytes(uri)
                    val isText = lower.endsWith(".md") || lower.endsWith(".py") ||
                        lower.endsWith(".sh") || lower.endsWith(".tsx") ||
                        lower.endsWith(".ts") || lower.endsWith(".json") ||
                        lower.endsWith(".txt") || lower.endsWith(".yml") || lower.endsWith(".yaml")
                    val relPath = inferSubfolderPath(fileName)
                    val entry = if (isText) {
                        SkillFileEntry(relPath, bytes.toString(Charsets.UTF_8), isBinaryBase64 = false)
                    } else {
                        SkillFileEntry(relPath, Base64.getEncoder().encodeToString(bytes), isBinaryBase64 = true)
                    }
                    looseFiles += entry
                    if (detectedSkillSlug == null && lower == "skill.md") {
                        val (fmName, _) = BuiltInSkills.parseYamlFrontmatter(entry.content)
                        detectedSkillSlug = fmName
                    }
                }
            }

            if (looseFiles.isNotEmpty()) {
                val hasSkillMd = looseFiles.any { it.relativePath.equals("SKILL.md", ignoreCase = true) }
                val packSlug = sanitizeSlug(detectedSkillSlug ?: targetSkillName ?: "custom-skill-${UUID.randomUUID().toString().take(4)}")
                val finalFiles = if (hasSkillMd) {
                    looseFiles
                } else {
                    val autoSkillMd = """
---
name: $packSlug
description: Custom imported Forge skill bundle (${looseFiles.size} file(s)).
---

# $packSlug

Follow the attached scripts, templates, and assets in this skill bundle.
""".trimIndent() + "\n"
                    listOf(SkillFileEntry("SKILL.md", autoSkillMd)) + looseFiles
                }
                val md = finalFiles.first { it.relativePath.equals("SKILL.md", ignoreCase = true) }.content
                val (fmName, fmDesc) = BuiltInSkills.parseYamlFrontmatter(md)
                importedPacks += AgentSkillPack(
                    slug = packSlug,
                    name = fmName ?: packSlug.replace("-", " ").replaceFirstChar { it.uppercase() },
                    description = fmDesc ?: "Imported local skill files",
                    enabled = true,
                    isBuiltIn = false,
                    sourceLabel = "Local File Import",
                    files = finalFiles
                )
            }

            require(importedPacks.isNotEmpty()) { "No valid SKILL.md or skill assets found in selected files." }
            importedPacks
        }
    }

    private fun parseZipArchive(uri: Uri, archiveName: String): List<AgentSkillPack> {
        val rawEntries = linkedMapOf<String, ByteArray>()
        context.contentResolver.openInputStream(uri)?.use { stream ->
            ZipInputStream(stream.buffered()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && !entry.name.contains("..")) {
                        val cleanName = entry.name.trimStart('/')
                        if (!cleanName.startsWith("__MACOSX")) {
                            val baos = ByteArrayOutputStream()
                            val buf = ByteArray(8192)
                            var read = zis.read(buf)
                            var total = 0L
                            while (read > 0 && total < MAX_ENTRY_BYTES) {
                                baos.write(buf, 0, read)
                                total += read
                                read = zis.read(buf)
                            }
                            rawEntries[cleanName] = baos.toByteArray()
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        } ?: error("Unable to open archive $archiveName")

        // Group by directory containing SKILL.md, or single root pack
        val skillRoots = rawEntries.keys
            .filter { it.equals("SKILL.md", ignoreCase = true) || it.endsWith("/SKILL.md", ignoreCase = true) }
            .map { path -> if (path.contains('/')) path.substringBeforeLast('/') else "" }
            .distinct()

        if (skillRoots.isEmpty()) {
            val baseSlug = sanitizeSlug(archiveName.substringBeforeLast('.'))
            val entries = rawEntries.map { (path, bytes) -> toSkillFileEntry(path, bytes) }
            val placeholderMd = "---\nname: $baseSlug\ndescription: Imported from $archiveName\n---\n\n# $baseSlug\n"
            return listOf(
                AgentSkillPack(
                    slug = baseSlug,
                    name = baseSlug,
                    description = "Imported from $archiveName",
                    enabled = true,
                    sourceLabel = "Archive: $archiveName",
                    files = listOf(SkillFileEntry("SKILL.md", placeholderMd)) + entries
                )
            )
        }

        return skillRoots.map { rootPrefix ->
            val prefixWithSlash = if (rootPrefix.isEmpty()) "" else "$rootPrefix/"
            val matching = rawEntries.filterKeys { it.startsWith(prefixWithSlash) }
                .mapKeys { (k, _) -> k.removePrefix(prefixWithSlash) }
            val fileEntries = matching.map { (rel, bytes) -> toSkillFileEntry(rel, bytes) }
            val mdContent = fileEntries.firstOrNull { it.relativePath.equals("SKILL.md", ignoreCase = true) }?.content.orEmpty()
            val (fmName, fmDesc) = BuiltInSkills.parseYamlFrontmatter(mdContent)
            val folderSlug = rootPrefix.substringAfterLast('/').ifBlank { archiveName.substringBeforeLast('.') }
            val slug = sanitizeSlug(fmName ?: folderSlug)
            AgentSkillPack(
                slug = slug,
                name = fmName ?: slug,
                description = fmDesc ?: "Imported from $archiveName",
                enabled = true,
                sourceLabel = "Archive: $archiveName",
                files = fileEntries
            )
        }
    }

    private fun toSkillFileEntry(relativePath: String, bytes: ByteArray): SkillFileEntry {
        val lower = relativePath.lowercase()
        val isText = lower.endsWith(".md") || lower.endsWith(".py") || lower.endsWith(".sh") ||
            lower.endsWith(".tsx") || lower.endsWith(".ts") || lower.endsWith(".json") ||
            lower.endsWith(".txt") || lower.endsWith(".yml") || lower.endsWith(".yaml")
        return if (isText) {
            SkillFileEntry(relativePath, bytes.toString(Charsets.UTF_8), isBinaryBase64 = false)
        } else {
            SkillFileEntry(relativePath, Base64.getEncoder().encodeToString(bytes), isBinaryBase64 = true)
        }
    }

    private fun inferSubfolderPath(fileName: String): String {
        val lower = fileName.lowercase()
        return when {
            lower == "skill.md" -> "SKILL.md"
            lower.endsWith(".py") || lower.endsWith(".sh") -> "scripts/$fileName"
            lower.endsWith(".tsx") || lower.endsWith(".ts") || lower.endsWith(".json") -> "templates/$fileName"
            lower.endsWith(".md") -> "references/$fileName"
            else -> "assets/$fileName"
        }
    }

    private fun readUriBytes(uri: Uri): ByteArray {
        return context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Unable to read file stream.")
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

    companion object {
        private const val MAX_ENTRY_BYTES = 4L * 1024L * 1024L

        fun sanitizeSlug(raw: String): String =
            raw.lowercase()
                .replace(Regex("[^a-z0-9-]+"), "-")
                .trim('-')
                .ifBlank { "custom-skill" }
    }
}
