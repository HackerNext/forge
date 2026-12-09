package com.forge.studio.domain.engine

import com.forge.studio.domain.model.FfmpegPipelineSpec
import com.forge.studio.domain.model.ForgeProject
import com.forge.studio.domain.model.RenderMode
import kotlinx.serialization.json.Json

data class ValidationIssue(
    val file: String,
    val severity: Severity,
    val message: String
) {
    enum class Severity { ERROR, WARNING }
}

data class ValidationReport(
    val passed: Boolean,
    val issues: List<ValidationIssue>,
    val detectedCompositionIds: List<String>
) {
    fun formatSummary(): String {
        if (issues.isEmpty()) {
            val comps = detectedCompositionIds.joinToString(", ").ifBlank { "none" }
            return "STATIC CHECK PASSED: 0 errors, 0 warnings. Registered compositions: [$comps]."
        }
        return buildString {
            appendLine(if (passed) "STATIC CHECK PASSED WITH WARNINGS:" else "STATIC CHECK FAILED:")
            issues.forEach { issue ->
                appendLine("- [${issue.severity}] ${issue.file}: ${issue.message}")
            }
        }.trim()
    }
}

object WorkspaceValidator {

    private val json = Json { ignoreUnknownKeys = true }

    private val compositionIdRegex = Regex("""<Composition(?:<[^<>]*>)?[\s\S]{0,400}?\bid\s*=\s*["']([^"']+)["']""")
    private val forbiddenImportRegex = Regex("""from\s+["'](?:node:)?(?:fs|child_process|net|dgram|tls|cluster)["']""")

    fun validate(project: ForgeProject): ValidationReport {
        val issues = mutableListOf<ValidationIssue>()
        val detectedCompositions = mutableListOf<String>()

        if (project.renderMode != RenderMode.FFMPEG_ONLY) {
            val indexFile = project.findFile("src/index.ts")
            if (indexFile == null) {
                issues += ValidationIssue("src/index.ts", ValidationIssue.Severity.ERROR, "Missing src/index.ts entrypoint.")
            } else if (!indexFile.content.contains("registerRoot")) {
                issues += ValidationIssue("src/index.ts", ValidationIssue.Severity.ERROR, "src/index.ts must call registerRoot(...).")
            }

            val rootFile = project.findFile("src/Root.tsx")
            if (rootFile == null) {
                issues += ValidationIssue("src/Root.tsx", ValidationIssue.Severity.ERROR, "Missing src/Root.tsx composition registry.")
            } else {
                val ids = compositionIdRegex.findAll(rootFile.content).map { it.groupValues[1] }.toList()
                detectedCompositions += ids
                if (ids.isEmpty()) {
                    issues += ValidationIssue("src/Root.tsx", ValidationIssue.Severity.ERROR, "No <Composition id=\"...\" /> found in src/Root.tsx.")
                } else if (project.compositionId !in ids) {
                    issues += ValidationIssue(
                        "src/Root.tsx",
                        ValidationIssue.Severity.WARNING,
                        "Active compositionId '${project.compositionId}' not found in Root.tsx ids=$ids."
                    )
                }
            }

            project.files.filter { it.path.endsWith(".ts") || it.path.endsWith(".tsx") }.forEach { file ->
                if (file.path.startsWith("src/")) {
                    forbiddenImportRegex.find(file.content)?.let { match ->
                        issues += ValidationIssue(
                            file.path,
                            ValidationIssue.Severity.ERROR,
                            "Browser-incompatible Node module import (${match.value}) inside Remotion src/."
                        )
                    }
                }
                checkBalancedDelimiters(file.content)?.let { errMsg ->
                    issues += ValidationIssue(file.path, ValidationIssue.Severity.ERROR, errMsg)
                }
            }
        }

        val pipelineFile = project.findFile("ffmpeg/pipeline.json")
        if (pipelineFile != null) {
            val parsed = runCatching {
                json.decodeFromString<FfmpegPipelineSpec>(pipelineFile.content)
            }
            if (parsed.isFailure) {
                issues += ValidationIssue(
                    "ffmpeg/pipeline.json",
                    ValidationIssue.Severity.ERROR,
                    "Invalid JSON in ffmpeg/pipeline.json: ${parsed.exceptionOrNull()?.message}"
                )
            } else {
                val spec = parsed.getOrThrow()
                if (spec.speedFactor !in 0.25f..4.0f) {
                    issues += ValidationIssue(
                        "ffmpeg/pipeline.json",
                        ValidationIssue.Severity.ERROR,
                        "speedFactor (${spec.speedFactor}) must be between 0.25 and 4.0."
                    )
                }
                if (spec.trimStartSec < 0f) {
                    issues += ValidationIssue(
                        "ffmpeg/pipeline.json",
                        ValidationIssue.Severity.ERROR,
                        "trimStartSec must be >= 0."
                    )
                }
                if (spec.trimEndSec != null && spec.trimEndSec <= spec.trimStartSec) {
                    issues += ValidationIssue(
                        "ffmpeg/pipeline.json",
                        ValidationIssue.Severity.ERROR,
                        "trimEndSec (${spec.trimEndSec}) must be greater than trimStartSec (${spec.trimStartSec})."
                    )
                }
                spec.subtitles.forEachIndexed { idx, cue ->
                    if (cue.endSec <= cue.startSec) {
                        issues += ValidationIssue(
                            "ffmpeg/pipeline.json",
                            ValidationIssue.Severity.ERROR,
                            "Subtitle #${idx + 1} endSec (${cue.endSec}) must exceed startSec (${cue.startSec})."
                        )
                    }
                }
                if (spec.inputAssetPath.isNotBlank()) {
                    val knownPaths = project.attachments.map { it.repoRelativePath }.toSet()
                    if (spec.inputAssetPath !in knownPaths) {
                        issues += ValidationIssue(
                            "ffmpeg/pipeline.json",
                            ValidationIssue.Severity.WARNING,
                            "inputAssetPath '${spec.inputAssetPath}' is not in attached local assets; runner will resolve relative to workspace."
                        )
                    }
                }
            }
        }

        val hasError = issues.any { it.severity == ValidationIssue.Severity.ERROR }
        return ValidationReport(
            passed = !hasError,
            issues = issues,
            detectedCompositionIds = detectedCompositions
        )
    }

    fun checkBalancedDelimiters(code: String): String? {
        val stack = ArrayDeque<Char>()
        var i = 0
        val n = code.length
        while (i < n) {
            val c = code[i]
            val next = if (i + 1 < n) code[i + 1] else '\u0000'

            // Skip line comments
            if (c == '/' && next == '/') {
                i += 2
                while (i < n && code[i] != '\n') i++
                continue
            }
            // Skip block comments
            if (c == '/' && next == '*') {
                i += 2
                while (i + 1 < n && !(code[i] == '*' && code[i + 1] == '/')) i++
                i += 2
                continue
            }
            // Skip single/double quoted strings
            if (c == '\'' || c == '"') {
                val quote = c
                i++
                while (i < n) {
                    if (code[i] == '\\') {
                        i += 2
                        continue
                    }
                    if (code[i] == quote) break
                    i++
                }
                i++
                continue
            }
            // Skip template literals while checking ${...} expressions safely
            if (c == '`') {
                i++
                var tmplBraceDepth = 0
                while (i < n) {
                    val ch = code[i]
                    if (ch == '\\') {
                        i += 2
                        continue
                    }
                    if (ch == '$' && i + 1 < n && code[i + 1] == '{' && tmplBraceDepth == 0) {
                        tmplBraceDepth++
                        i += 2
                        continue
                    }
                    if (tmplBraceDepth > 0) {
                        if (ch == '{') tmplBraceDepth++
                        else if (ch == '}') tmplBraceDepth--
                        i++
                        continue
                    }
                    if (ch == '`') break
                    i++
                }
                i++
                continue
            }

            when (c) {
                '{', '(', '[' -> stack.addLast(c)
                '}', ')', ']' -> {
                    val expected = when (c) {
                        '}' -> '{'
                        ')' -> '('
                        else -> '['
                    }
                    if (stack.isEmpty() || stack.removeLast() != expected) {
                        return "Unmatched closing '$c' near char offset $i."
                    }
                }
            }
            i++
        }
        return if (stack.isNotEmpty()) {
            "Unclosed delimiter '${stack.last()}' at end of file."
        } else {
            null
        }
    }
}
