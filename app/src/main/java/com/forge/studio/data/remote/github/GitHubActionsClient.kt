package com.forge.studio.data.remote.github

import com.forge.studio.data.templates.BuiltInSkills
import com.forge.studio.domain.model.AgentSkillPack
import com.forge.studio.domain.model.CloudJobStep
import com.forge.studio.domain.model.CloudRunStatus
import com.forge.studio.domain.model.GitHubConfig
import com.forge.studio.domain.model.MediaAttachment
import com.forge.studio.domain.model.SkillFileEntry
import com.forge.studio.domain.model.WorkspaceFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

class GitHubActionsClient {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val apiClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val req = chain.request().newBuilder()
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "ForgeStudio-Android/2.0")
                .build()
            chain.proceed(req)
        }
        .build()

    private val retrofitService: GitHubRetrofitService = Retrofit.Builder()
        .baseUrl("$API_BASE/")
        .client(apiClient)
        .addConverterFactory(json.asConverterFactory(jsonMediaType))
        .build()
        .create(GitHubRetrofitService::class.java)

    private val noRedirectClient = apiClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    suspend fun verifyRepository(config: GitHubConfig): Result<RepoVerificationResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(config.isConfigured()) { "GitHub token, username, and repository are required." }
            val auth = "Bearer ${config.token}"
            val repo = retrofitService.getRepository(auth, config.owner, config.repo)

            val hasWorkflow = fileExists(config, ".github/workflows/${config.workflowFile}")
            val hasAgentPy = fileExists(config, "forge_agent.py")
            val hasPackageJson = fileExists(config, "${config.workspaceDir.trim('/')}/package.json")
            val secretNames = runCatching {
                retrofitService.listRepoSecrets(auth, config.owner, config.repo).secrets.map { it.name }.toSet()
            }.getOrDefault(emptySet())
            val runs = runCatching { listWorkflowRuns(config).getOrDefault(emptyList()) }.getOrDefault(emptyList())

            RepoVerificationResult(
                repoFullName = repo.fullName,
                defaultBranch = repo.defaultBranch,
                hasRenderWorkflow = hasWorkflow,
                hasForgeAgentPy = hasAgentPy,
                hasEnginePackageJson = hasPackageJson,
                armedSecretNames = secretNames,
                recentRunsCount = runs.size
            )
        }
    }

    /**
     * Fetches Agent Skill packs (`SKILL.md` + scripts/templates/references/assets) from any public or private GitHub repo,
     * such as `remotion-dev/skills` or `haidrrrry/claude-remotion-skill`.
     */
    suspend fun fetchSkillsFromGitHubRepo(
        repoInput: String,
        tokenOptional: String = ""
    ): Result<List<AgentSkillPack>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleaned = repoInput.trim()
                .removePrefix("https://github.com/")
                .removePrefix("http://github.com/")
                .trim('/')
            val parts = cleaned.split('/')
            require(parts.size >= 2) { "Enter repository as owner/repo (e.g. remotion-dev/skills)." }
            val owner = parts[0]
            val repo = parts[1].removeSuffix(".git")
            val authHeader = tokenOptional.trim().takeIf { it.isNotBlank() }?.let { "Bearer $it" }

            val repoInfo = retrofitService.getRepository(authHeader, owner, repo)
            val treeResp = retrofitService.getGitTree(authHeader, owner, repo, repoInfo.defaultBranch, 1)

            val skillMdNodes = treeResp.tree.filter {
                it.type == "blob" &&
                    (it.path.equals("SKILL.md", ignoreCase = true) || it.path.endsWith("/SKILL.md", ignoreCase = true))
            }
            require(skillMdNodes.isNotEmpty()) {
                "No SKILL.md packs found in $owner/$repo."
            }

            val packs = mutableListOf<AgentSkillPack>()
            for (skillNode in skillMdNodes.take(12)) {
                val rootPrefix = if (skillNode.path.contains('/')) {
                    skillNode.path.substringBeforeLast('/') + "/"
                } else {
                    ""
                }
                val folderSlug = skillNode.path.substringBeforeLast('/', repo).substringAfterLast('/').ifBlank { repo }

                val matchingBlobs = treeResp.tree.filter { node ->
                    node.type == "blob" &&
                        node.path.startsWith(rootPrefix) &&
                        node.size <= 512_000L &&
                        isAllowedSkillAsset(node.path.removePrefix(rootPrefix))
                }.take(24)

                val entries = mutableListOf<SkillFileEntry>()
                for (blobNode in matchingBlobs) {
                    val relPath = blobNode.path.removePrefix(rootPrefix)
                    val blob = retrofitService.getBlob(authHeader, owner, repo, blobNode.sha)
                    val rawB64 = blob.content.replace("\n", "").replace("\r", "")
                    val bytes = runCatching { Base64.getDecoder().decode(rawB64) }.getOrNull() ?: continue
                    val lower = relPath.lowercase()
                    val isText = lower.endsWith(".md") || lower.endsWith(".py") || lower.endsWith(".sh") ||
                        lower.endsWith(".tsx") || lower.endsWith(".ts") || lower.endsWith(".json") ||
                        lower.endsWith(".txt") || lower.endsWith(".yml") || lower.endsWith(".yaml")
                    entries += if (isText) {
                        SkillFileEntry(relPath, bytes.toString(Charsets.UTF_8), isBinaryBase64 = false)
                    } else {
                        SkillFileEntry(relPath, rawB64, isBinaryBase64 = true)
                    }
                }

                val mdText = entries.firstOrNull { it.relativePath.equals("SKILL.md", ignoreCase = true) }?.content.orEmpty()
                val (fmName, fmDesc) = BuiltInSkills.parseYamlFrontmatter(mdText)
                val slug = (fmName ?: folderSlug).lowercase().replace(Regex("[^a-z0-9-]+"), "-").trim('-')
                    .ifBlank { "github-skill" }

                packs += AgentSkillPack(
                    slug = slug,
                    name = fmName ?: folderSlug,
                    description = fmDesc ?: "Imported from github.com/$owner/$repo",
                    enabled = true,
                    isBuiltIn = false,
                    sourceLabel = "GitHub: $owner/$repo",
                    files = entries
                )
            }
            packs
        }
    }

    private fun isAllowedSkillAsset(relPath: String): Boolean {
        val lower = relPath.lowercase()
        return lower == "skill.md" ||
            lower.startsWith("scripts/") ||
            lower.startsWith("templates/") ||
            lower.startsWith("references/") ||
            lower.startsWith("assets/") ||
            lower.startsWith("rules/") ||
            lower.endsWith(".md") ||
            lower.endsWith(".tsx") ||
            lower.endsWith(".py")
    }

    suspend fun commitCloudBundleAtomically(
        config: GitHubConfig,
        textFiles: Map<String, String>,
        base64Files: Map<String, String>,
        attachments: List<MediaAttachment>,
        commitMessage: String
    ): Result<String> {
        val dir = config.workspaceDir.trim('/')
        val binaryEntries = linkedMapOf<String, ByteArray>()
        attachments.forEach { att ->
            val localFile = File(att.localFilePath)
            if (localFile.exists() && localFile.length() <= MAX_ATTACHMENT_BYTES) {
                val repoPath = "$dir/${att.repoRelativePath.trimStart('/')}"
                binaryEntries[repoPath] = localFile.readBytes()
            }
        }
        return commitEntriesAtomically(
            config = config,
            textEntries = textFiles,
            base64Entries = base64Files,
            binaryEntries = binaryEntries,
            commitMessage = commitMessage
        )
    }

    suspend fun commitWorkspaceAtomically(
        config: GitHubConfig,
        workspaceFiles: List<WorkspaceFile>,
        attachments: List<MediaAttachment>,
        commitMessage: String
    ): Result<String> {
        val dir = config.workspaceDir.trim('/')
        val textEntries = linkedMapOf<String, String>()
        workspaceFiles.forEach { file ->
            val repoPath = if (file.path.startsWith(".github/") || file.path.startsWith("$dir/")) {
                file.path
            } else {
                "$dir/${file.path.trimStart('/')}"
            }
            textEntries[repoPath] = file.content
        }

        val binaryEntries = linkedMapOf<String, ByteArray>()
        attachments.forEach { att ->
            val localFile = File(att.localFilePath)
            if (localFile.exists() && localFile.length() <= MAX_ATTACHMENT_BYTES) {
                val repoPath = "$dir/${att.repoRelativePath.trimStart('/')}"
                binaryEntries[repoPath] = localFile.readBytes()
            }
        }

        return commitEntriesAtomically(
            config = config,
            textEntries = textEntries,
            base64Entries = emptyMap(),
            binaryEntries = binaryEntries,
            commitMessage = commitMessage
        )
    }

    private suspend fun commitEntriesAtomically(
        config: GitHubConfig,
        textEntries: Map<String, String>,
        base64Entries: Map<String, String>,
        binaryEntries: Map<String, ByteArray>,
        commitMessage: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(config.isConfigured()) { "GitHub configuration incomplete." }
            val branch = config.branch.ifBlank { "main" }

            var baseCommitSha = getBranchHeadShaOrNull(config, branch)
            if (baseCommitSha == null) {
                val repo = executeJson<GitHubRepoResponse>(
                    apiRequest("$API_BASE/repos/${config.owner}/${config.repo}", config.token).get().build()
                )
                val defaultHead = getBranchHeadShaOrNull(config, repo.defaultBranch)
                if (defaultHead != null) {
                    createBranchRef(config, branch, defaultHead)
                    baseCommitSha = defaultHead
                } else {
                    val firstText = textEntries.entries.firstOrNull()
                        ?: error("Cannot initialize empty repository with no files.")
                    putFileViaContentsApi(
                        config,
                        firstText.key,
                        firstText.value.toByteArray(Charsets.UTF_8),
                        branch,
                        commitMessage
                    )
                    baseCommitSha = getBranchHeadShaOrNull(config, branch)
                        ?: error("Failed to initialize branch $branch.")
                }
            }

            val baseCommit = executeJson<GitHubCommitResponse>(
                apiRequest(
                    "$API_BASE/repos/${config.owner}/${config.repo}/git/commits/$baseCommitSha",
                    config.token
                ).get().build()
            )

            val treeEntries = mutableListOf<GitHubTreeEntryRequest>()
            textEntries.forEach { (path, content) ->
                val blobSha = createBlob(config, content, "utf-8")
                treeEntries += GitHubTreeEntryRequest(path = path, sha = blobSha)
            }
            base64Entries.forEach { (path, b64) ->
                val blobSha = createBlob(config, b64, "base64")
                treeEntries += GitHubTreeEntryRequest(path = path, sha = blobSha)
            }
            binaryEntries.forEach { (path, bytes) ->
                val b64 = Base64.getEncoder().encodeToString(bytes)
                val blobSha = createBlob(config, b64, "base64")
                treeEntries += GitHubTreeEntryRequest(path = path, sha = blobSha)
            }

            val treeReq = GitHubCreateTreeRequest(baseTree = baseCommit.tree.sha, tree = treeEntries)
            val newTree = executeJson<GitHubShaResponse>(
                apiRequest("$API_BASE/repos/${config.owner}/${config.repo}/git/trees", config.token)
                    .post(json.encodeToString(treeReq).toRequestBody(jsonMediaType))
                    .build()
            )

            val commitReq = GitHubCreateCommitRequest(
                message = commitMessage,
                tree = newTree.sha,
                parents = listOf(baseCommitSha)
            )
            val newCommit = executeJson<GitHubShaResponse>(
                apiRequest("$API_BASE/repos/${config.owner}/${config.repo}/git/commits", config.token)
                    .post(json.encodeToString(commitReq).toRequestBody(jsonMediaType))
                    .build()
            )

            val refPatchBody = buildJsonObject {
                put("sha", newCommit.sha)
                put("force", false)
            }.toString()
            executeRaw(
                apiRequest("$API_BASE/repos/${config.owner}/${config.repo}/git/refs/heads/$branch", config.token)
                    .patch(refPatchBody.toRequestBody(jsonMediaType))
                    .build()
            )
            newCommit.sha
        }
    }

    suspend fun triggerWorkflowDispatch(
        config: GitHubConfig,
        inputs: Map<String, String>
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(config.isConfigured()) { "GitHub configuration incomplete." }
            val branch = config.branch.ifBlank { "main" }
            val url = "$API_BASE/repos/${config.owner}/${config.repo}/actions/workflows/${config.workflowFile}/dispatches"
            val body = json.encodeToString(GitHubWorkflowDispatchRequest(ref = branch, inputs = inputs))
            executeRaw(apiRequest(url, config.token).post(body.toRequestBody(jsonMediaType)).build())
            Unit
        }
    }

    suspend fun listWorkflowRuns(config: GitHubConfig, perPage: Int = 12): Result<List<GitHubWorkflowRun>> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(config.isConfigured()) { "GitHub configuration incomplete." }
                val url =
                    "$API_BASE/repos/${config.owner}/${config.repo}/actions/workflows/${config.workflowFile}/runs?per_page=$perPage"
                executeJson<GitHubWorkflowRunsResponse>(apiRequest(url, config.token).get().build()).workflowRuns
            }
        }

    suspend fun getRunJobs(config: GitHubConfig, runId: Long): Result<List<CloudJobStep>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = "$API_BASE/repos/${config.owner}/${config.repo}/actions/runs/$runId/jobs"
                val resp = executeJson<GitHubJobsResponse>(apiRequest(url, config.token).get().build())
                resp.jobs.flatMap { job ->
                    job.steps.map { step ->
                        CloudJobStep(
                            name = step.name,
                            status = step.status,
                            conclusion = step.conclusion,
                            number = step.number
                        )
                    }
                }
            }
        }

    suspend fun getRunPrimaryJobLogs(config: GitHubConfig, runId: Long): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val jobsUrl = "$API_BASE/repos/${config.owner}/${config.repo}/actions/runs/$runId/jobs"
                val jobsResp = executeJson<GitHubJobsResponse>(apiRequest(jobsUrl, config.token).get().build())
                val jobId = jobsResp.jobs.firstOrNull()?.id ?: error("No jobs found for run $runId")
                val logUrl = "$API_BASE/repos/${config.owner}/${config.repo}/actions/jobs/$jobId/logs"

                noRedirectClient.newCall(apiRequest(logUrl, config.token).get().build()).execute().use { resp ->
                    if (resp.code in listOf(301, 302, 303, 307, 308)) {
                        val redirectUrl = resp.header("Location") ?: error("Missing log redirect URL")
                        downloadClient.newCall(Request.Builder().url(redirectUrl).get().build()).execute().use { logResp ->
                            if (!logResp.isSuccessful) error("Failed fetching logs: HTTP ${logResp.code}")
                            logResp.body?.string().orEmpty()
                        }
                    } else if (resp.isSuccessful) {
                        resp.body?.string().orEmpty()
                    } else {
                        error("Unable to fetch job logs: HTTP ${resp.code}")
                    }
                }
            }
        }

    suspend fun downloadRunArtifact(
        config: GitHubConfig,
        runId: Long,
        jobId: String,
        destDir: File
    ): Result<ExtractedArtifactResult> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "$API_BASE/repos/${config.owner}/${config.repo}/actions/runs/$runId/artifacts"
            val artifactsResp = executeJson<GitHubArtifactsResponse>(apiRequest(url, config.token).get().build())
            val targetArtifact = artifactsResp.artifacts.firstOrNull {
                !it.expired && it.name == "forge-render-$jobId"
            } ?: artifactsResp.artifacts.firstOrNull { !it.expired }
                ?: error("No downloadable render artifacts found for run $runId.")

            destDir.mkdirs()
            val zipFile = File(destDir, "artifact.zip")

            noRedirectClient.newCall(
                apiRequest(targetArtifact.archiveDownloadUrl, config.token).get().build()
            ).execute().use { resp ->
                when {
                    resp.code in listOf(301, 302, 303, 307, 308) -> {
                        val redirectUrl = resp.header("Location")
                            ?: error("Artifact redirect missing Location header")
                        downloadClient.newCall(Request.Builder().url(redirectUrl).get().build())
                            .execute()
                            .use { dlResp ->
                                if (!dlResp.isSuccessful) error("Artifact download failed: HTTP ${dlResp.code}")
                                dlResp.body?.byteStream()?.use { input ->
                                    zipFile.outputStream().use { out -> input.copyTo(out) }
                                } ?: error("Empty artifact body")
                            }
                    }
                    resp.isSuccessful -> {
                        resp.body?.byteStream()?.use { input ->
                            zipFile.outputStream().use { out -> input.copyTo(out) }
                        } ?: error("Empty artifact body")
                    }
                    else -> error("Artifact fetch failed: HTTP ${resp.code}")
                }
            }

            unzipAndParseArtifact(zipFile, destDir)
        }
    }

    suspend fun cancelWorkflowRun(config: GitHubConfig, runId: Long): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "$API_BASE/repos/${config.owner}/${config.repo}/actions/runs/$runId/cancel"
            executeRaw(apiRequest(url, config.token).post("".toRequestBody(null)).build())
            Unit
        }
    }

    private fun unzipAndParseArtifact(zipFile: File, destDir: File): ExtractedArtifactResult {
        val destCanonical = destDir.canonicalPath
        var finalVideoPath: String? = null
        var fallbackVideoPath: String? = null
        val framePaths = mutableListOf<String>()
        var qaReportJson: String? = null
        var storyboardJson: String? = null
        var reportJson: String? = null
        var probeJson: String? = null
        var diagnosticsJson: String? = null
        val logs = linkedMapOf<String, String>()

        ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val fileName = File(entry.name).name
                    val isFrame = (entry.name.contains("qa_frames/") || entry.name.contains("frames/")) &&
                        fileName.endsWith(".png", ignoreCase = true)
                    val outTarget = if (isFrame) {
                        File(File(destDir, "qa_frames").apply { mkdirs() }, fileName)
                    } else {
                        File(destDir, fileName)
                    }
                    if (!outTarget.canonicalPath.startsWith(destCanonical)) {
                        error("Blocked unsafe zip entry: ${entry.name}")
                    }
                    outTarget.outputStream().use { out -> zis.copyTo(out) }

                    when {
                        fileName == "forge_final.mp4" -> finalVideoPath = outTarget.absolutePath
                        fileName == "forge_draft.mp4" || fileName.startsWith("output.") ->
                            fallbackVideoPath = outTarget.absolutePath
                        isFrame -> framePaths += outTarget.absolutePath
                        fileName == "qa_report.json" -> qaReportJson = outTarget.readText()
                        fileName == "storyboard.json" -> storyboardJson = outTarget.readText()
                        fileName == "render_report.json" -> reportJson = outTarget.readText()
                        fileName == "probe.json" -> probeJson = outTarget.readText()
                        fileName == "diagnostics.json" -> diagnosticsJson = outTarget.readText()
                        fileName.endsWith(".log") -> logs[fileName] = outTarget.readText()
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        zipFile.delete()

        return ExtractedArtifactResult(
            videoPath = finalVideoPath ?: fallbackVideoPath,
            framePaths = framePaths.sorted(),
            qaReportJson = qaReportJson,
            storyboardJson = storyboardJson,
            reportJson = reportJson,
            probeJson = probeJson,
            diagnosticsJson = diagnosticsJson,
            logs = logs
        )
    }

    private fun fileExists(config: GitHubConfig, repoPath: String): Boolean {
        val branch = config.branch.ifBlank { "main" }
        val url = "$API_BASE/repos/${config.owner}/${config.repo}/contents/${repoPath.trimStart('/')}?ref=$branch"
        return apiClient.newCall(apiRequest(url, config.token).get().build()).execute().use { it.isSuccessful }
    }

    private fun getBranchHeadShaOrNull(config: GitHubConfig, branch: String): String? {
        val url = "$API_BASE/repos/${config.owner}/${config.repo}/git/ref/heads/$branch"
        apiClient.newCall(apiRequest(url, config.token).get().build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string().orEmpty()
            return runCatching { json.decodeFromString<GitHubRefResponse>(body).obj.sha }.getOrNull()
        }
    }

    private fun createBranchRef(config: GitHubConfig, branch: String, sha: String) {
        val body = buildJsonObject {
            put("ref", "refs/heads/$branch")
            put("sha", sha)
        }.toString()
        executeRaw(
            apiRequest("$API_BASE/repos/${config.owner}/${config.repo}/git/refs", config.token)
                .post(body.toRequestBody(jsonMediaType))
                .build()
        )
    }

    private fun putFileViaContentsApi(
        config: GitHubConfig,
        repoPath: String,
        contentBytes: ByteArray,
        branch: String,
        message: String
    ) {
        val url = "$API_BASE/repos/${config.owner}/${config.repo}/contents/${repoPath.trimStart('/')}"
        val existingSha = apiClient.newCall(apiRequest("$url?ref=$branch", config.token).get().build())
            .execute().use { resp ->
                if (resp.isSuccessful) {
                    runCatching {
                        json.decodeFromString<GitHubContentFileResponse>(resp.body?.string().orEmpty()).sha
                    }.getOrNull()
                } else null
            }
        val req = GitHubPutContentRequest(
            message = message,
            content = Base64.getEncoder().encodeToString(contentBytes),
            branch = branch,
            sha = existingSha
        )
        executeRaw(apiRequest(url, config.token).put(json.encodeToString(req).toRequestBody(jsonMediaType)).build())
    }

    private fun createBlob(config: GitHubConfig, content: String, encoding: String): String {
        val url = "$API_BASE/repos/${config.owner}/${config.repo}/git/blobs"
        val req = GitHubBlobRequest(content = content, encoding = encoding)
        return executeJson<GitHubShaResponse>(
            apiRequest(url, config.token).post(json.encodeToString(req).toRequestBody(jsonMediaType)).build()
        ).sha
    }

    private fun apiRequest(url: String, token: String): Request.Builder {
        return Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
    }

    private inline fun <reified T> executeJson(request: Request): T {
        val raw = executeRaw(request)
        return json.decodeFromString(raw)
    }

    private fun executeRaw(request: Request): String {
        apiClient.newCall(request).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                error("GitHub API ${resp.code} on ${request.url.encodedPath}: ${bodyStr.take(400)}")
            }
            return bodyStr
        }
    }

    companion object {
        private const val API_BASE = "https://api.github.com"
        private const val MAX_ATTACHMENT_BYTES = 24L * 1024L * 1024L

        fun mapRunStatus(status: String, conclusion: String?): CloudRunStatus {
            return when (status.lowercase()) {
                "queued", "waiting", "requested", "pending" -> CloudRunStatus.QUEUED
                "in_progress" -> CloudRunStatus.IN_PROGRESS
                "completed" -> when (conclusion?.lowercase()) {
                    "success" -> CloudRunStatus.COMPLETED_SUCCESS
                    "cancelled", "skipped" -> CloudRunStatus.CANCELLED
                    else -> CloudRunStatus.COMPLETED_FAILURE
                }
                else -> CloudRunStatus.QUEUED
            }
        }
    }
}
