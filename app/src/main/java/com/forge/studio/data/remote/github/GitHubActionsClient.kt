package com.forge.studio.data.remote.github

import com.forge.studio.data.remote.NetworkModule
import com.forge.studio.data.templates.BuiltInSkills
import com.forge.studio.domain.model.AgentSkillPack
import com.forge.studio.domain.model.CloudJobStep
import com.forge.studio.domain.model.CloudRunStatus
import com.forge.studio.domain.model.GitHubConfig
import com.forge.studio.domain.model.MediaAttachment
import com.forge.studio.domain.model.SkillFileEntry
import com.forge.studio.domain.model.WorkspaceFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.Base64
import java.util.zip.ZipInputStream

interface CloudGitHubClient {
    suspend fun commitCloudBundleAtomically(
        config: GitHubConfig,
        textFiles: Map<String, String>,
        base64Files: Map<String, String>,
        attachments: List<MediaAttachment>,
        commitMessage: String
    ): Result<String>

    suspend fun commitWorkspaceAtomically(
        config: GitHubConfig,
        workspaceFiles: List<WorkspaceFile>,
        attachments: List<MediaAttachment>,
        commitMessage: String
    ): Result<String>

    suspend fun triggerWorkflowDispatch(
        config: GitHubConfig,
        inputs: Map<String, String>
    ): Result<Unit>

    suspend fun listWorkflowRuns(config: GitHubConfig, perPage: Int = 12): Result<List<GitHubWorkflowRun>>

    suspend fun getRunJobs(config: GitHubConfig, runId: Long): Result<List<CloudJobStep>>

    suspend fun downloadRunArtifact(
        config: GitHubConfig,
        runId: Long,
        jobId: String,
        destDir: File
    ): Result<ExtractedArtifactResult>

    suspend fun getRunPrimaryJobLogs(config: GitHubConfig, runId: Long): Result<String>
}

class GitHubActionsClient(
    private val apiClient: OkHttpClient = NetworkModule.gitHubApiClient,
    private val downloadClient: OkHttpClient = NetworkModule.downloadHttpClient,
    private val retrofitService: GitHubRetrofitService = NetworkModule.createGitHubRetrofitService(apiClient)
) : CloudGitHubClient {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val noRedirectClient = apiClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    suspend fun verifyRepository(config: GitHubConfig): Result<RepoVerificationResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(config.isConfigured()) { "GitHub token, username, and repository are required." }
            val trimmedConfig = normalizeConfig(config)
            val auth = "Bearer ${trimmedConfig.token}"

            val userResp = retrofitService.getAuthenticatedUser(auth)
            if (!userResp.isSuccessful) {
                userResp.errorBody()?.close()
                val msg = when (userResp.code()) {
                    401 -> "Invalid or expired GitHub token (HTTP 401)"
                    403 -> "GitHub token rejected or rate-limited (HTTP 403)"
                    else -> "GitHub token check failed: HTTP ${userResp.code()}"
                }
                error(msg)
            }
            val authenticatedUser = userResp.body()?.login.orEmpty()

            val repoResp = retrofitService.getRepositoryResponse(auth, trimmedConfig.owner, trimmedConfig.repo)
            if (repoResp.code() == 404) {
                repoResp.errorBody()?.close()
                RepoVerificationResult(
                    repoFullName = trimmedConfig.repoSlug(),
                    defaultBranch = trimmedConfig.branch.ifBlank { "main" },
                    hasRenderWorkflow = false,
                    hasForgeAgentPy = false,
                    hasEnginePackageJson = false,
                    armedSecretNames = emptySet(),
                    recentRunsCount = 0,
                    authenticatedUser = authenticatedUser,
                    repoExists = false
                )
            } else if (!repoResp.isSuccessful) {
                repoResp.errorBody()?.close()
                error("HTTP ${repoResp.code()} checking ${trimmedConfig.repoSlug()}")
            } else {
                val repo = repoResp.body() ?: error("Empty repository response for ${trimmedConfig.repoSlug()}")
                buildVerifiedRepoResult(trimmedConfig, auth, repo, authenticatedUser)
            }
        }
    }

    private suspend fun buildVerifiedRepoResult(
        config: GitHubConfig,
        auth: String,
        repo: GitHubRepoResponse,
        authenticatedUser: String
    ): RepoVerificationResult {
        val hasWorkflow = fileExists(config, ".github/workflows/${config.workflowFile}")
        val hasAgentPy = fileExists(config, "forge_agent.py")
        val hasPackageJson = fileExists(config, "${config.workspaceDir.trim('/')}/package.json")
        val secretNames = runCatching {
            retrofitService.listRepoSecrets(auth, config.owner, config.repo).secrets.map { it.name }.toSet()
        }.getOrDefault(emptySet())
        val runs = runCatching { listWorkflowRuns(config).getOrDefault(emptyList()) }.getOrDefault(emptyList())

        return RepoVerificationResult(
            repoFullName = repo.fullName.ifBlank { config.repoSlug() },
            defaultBranch = repo.defaultBranch.ifBlank { config.branch.ifBlank { "main" } },
            hasRenderWorkflow = hasWorkflow,
            hasForgeAgentPy = hasAgentPy,
            hasEnginePackageJson = hasPackageJson,
            armedSecretNames = secretNames,
            recentRunsCount = runs.size,
            authenticatedUser = authenticatedUser,
            repoExists = true
        )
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

    override suspend fun commitCloudBundleAtomically(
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

    override suspend fun commitWorkspaceAtomically(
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

    suspend fun ensureRepositoryExists(config: GitHubConfig): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            require(config.isConfigured()) { "GitHub token, username, and repository are required." }
            val (_, created) = fetchOrCreateRepository(normalizeConfig(config))
            created
        }
    }

    private suspend fun fetchOrCreateRepository(config: GitHubConfig): Pair<GitHubRepoResponse, Boolean> {
        val auth = "Bearer ${config.token}"
        val repoResp = retrofitService.getRepositoryResponse(auth, config.owner, config.repo)
        return when {
            repoResp.code() == 404 -> {
                repoResp.errorBody()?.close()
                createUserRepository(config) to true
            }
            repoResp.isSuccessful -> {
                val repo = repoResp.body() ?: error("Empty repository response for ${config.repoSlug()}")
                repo to false
            }
            else -> {
                repoResp.errorBody()?.close()
                error("HTTP ${repoResp.code()} checking ${config.repoSlug()}")
            }
        }
    }

    private fun normalizeConfig(config: GitHubConfig): GitHubConfig = config.copy(
        token = config.token.trim(),
        owner = config.owner.trim().ifBlank { "HackerNext" },
        repo = config.repo.trim().ifBlank { "forge-render-engine" },
        branch = config.branch.trim().ifBlank { "main" },
        workflowFile = config.workflowFile.trim().ifBlank { "forge-render.yml" },
        workspaceDir = config.workspaceDir.trim().ifBlank { "work" }
    )

    private suspend fun createUserRepository(config: GitHubConfig): GitHubRepoResponse {
        val auth = "Bearer ${config.token}"
        val resp = retrofitService.createUserRepository(
            authHeader = auth,
            request = GitHubCreateRepoRequest(
                name = config.repo,
                description = "Forge Cloud Render Engine (Remotion + FFmpeg + AI Skills)",
                private = true,
                autoInit = false
            )
        )
        if (!resp.isSuccessful) {
            val detail = runCatching { resp.errorBody()?.string()?.take(200) }.getOrNull().orEmpty()
            val msg = when (resp.code()) {
                401 -> "Invalid or expired GitHub token (HTTP 401)"
                403 -> "GitHub token lacks repo creation permission (HTTP 403)"
                422 -> "Unable to create repo '${config.repo}' (HTTP 422): $detail"
                else -> "Failed creating repo '${config.repo}': HTTP ${resp.code()}"
            }
            error(msg)
        }
        return resp.body() ?: GitHubRepoResponse(
            name = config.repo,
            fullName = config.repoSlug(),
            defaultBranch = config.branch.ifBlank { "main" },
            private = true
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
            val trimmedConfig = normalizeConfig(config)
            val branch = trimmedConfig.branch.ifBlank { "main" }

            var baseCommitSha = getBranchHeadShaOrNull(trimmedConfig, branch)
            var initializedPath: String? = null
            if (baseCommitSha == null) {
                val (repo, _) = fetchOrCreateRepository(trimmedConfig)

                val defaultHead = if (repo.defaultBranch.isNotBlank()) {
                    getBranchHeadShaOrNull(trimmedConfig, repo.defaultBranch)
                } else {
                    null
                }
                if (defaultHead != null) {
                    if (repo.defaultBranch != branch) {
                        createBranchRef(trimmedConfig, branch, defaultHead)
                    }
                    baseCommitSha = defaultHead
                } else {
                    val (initPath, initBytes) = firstEntryForInit(textEntries, base64Entries, binaryEntries)
                    putFileViaContentsApi(
                        config = trimmedConfig,
                        repoPath = initPath,
                        contentBytes = initBytes,
                        branch = branch,
                        message = commitMessage,
                        retryOn404 = true
                    )
                    initializedPath = initPath
                    baseCommitSha = getBranchHeadShaOrNull(trimmedConfig, branch)
                        ?: error("Failed to initialize branch $branch.")
                }
            }

            val baseCommit = executeJson<GitHubCommitResponse>(
                apiRequest(
                    "$API_BASE/repos/${trimmedConfig.owner}/${trimmedConfig.repo}/git/commits/$baseCommitSha",
                    trimmedConfig.token
                ).get().build()
            )

            val treeEntries = mutableListOf<GitHubTreeEntryRequest>()
            textEntries.forEach { (path, content) ->
                if (path != initializedPath) {
                    val blobSha = createBlob(trimmedConfig, content, "utf-8")
                    treeEntries += GitHubTreeEntryRequest(path = path, sha = blobSha)
                }
            }
            base64Entries.forEach { (path, b64) ->
                if (path != initializedPath) {
                    val blobSha = createBlob(trimmedConfig, b64, "base64")
                    treeEntries += GitHubTreeEntryRequest(path = path, sha = blobSha)
                }
            }
            binaryEntries.forEach { (path, bytes) ->
                if (path != initializedPath) {
                    val b64 = Base64.getEncoder().encodeToString(bytes)
                    val blobSha = createBlob(trimmedConfig, b64, "base64")
                    treeEntries += GitHubTreeEntryRequest(path = path, sha = blobSha)
                }
            }

            if (treeEntries.isEmpty() && initializedPath != null) {
                baseCommitSha
            } else {
                val treeReq = GitHubCreateTreeRequest(baseTree = baseCommit.tree.sha, tree = treeEntries)
                val newTree = executeJson<GitHubShaResponse>(
                    apiRequest("$API_BASE/repos/${trimmedConfig.owner}/${trimmedConfig.repo}/git/trees", trimmedConfig.token)
                        .post(json.encodeToString(treeReq).toRequestBody(jsonMediaType))
                        .build()
                )

                val commitReq = GitHubCreateCommitRequest(
                    message = commitMessage,
                    tree = newTree.sha,
                    parents = listOf(baseCommitSha)
                )
                val newCommit = executeJson<GitHubShaResponse>(
                    apiRequest("$API_BASE/repos/${trimmedConfig.owner}/${trimmedConfig.repo}/git/commits", trimmedConfig.token)
                        .post(json.encodeToString(commitReq).toRequestBody(jsonMediaType))
                        .build()
                )

                val refPatchBody = buildJsonObject {
                    put("sha", newCommit.sha)
                    put("force", false)
                }.toString()
                executeRaw(
                    apiRequest("$API_BASE/repos/${trimmedConfig.owner}/${trimmedConfig.repo}/git/refs/heads/$branch", trimmedConfig.token)
                        .patch(refPatchBody.toRequestBody(jsonMediaType))
                        .build()
                )
                newCommit.sha
            }
        }
    }

    private fun firstEntryForInit(
        textEntries: Map<String, String>,
        base64Entries: Map<String, String>,
        binaryEntries: Map<String, ByteArray>
    ): Pair<String, ByteArray> {
        textEntries.entries.firstOrNull()?.let {
            return it.key to it.value.toByteArray(Charsets.UTF_8)
        }
        base64Entries.entries.firstOrNull()?.let {
            return it.key to Base64.getDecoder().decode(it.value)
        }
        binaryEntries.entries.firstOrNull()?.let {
            return it.key to it.value
        }
        error("Cannot initialize empty repository with no files.")
    }

    override suspend fun triggerWorkflowDispatch(
        config: GitHubConfig,
        inputs: Map<String, String>
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(config.isConfigured()) { "GitHub configuration incomplete." }
            val trimmedConfig = normalizeConfig(config)
            val url =
                "$API_BASE/repos/${trimmedConfig.owner}/${trimmedConfig.repo}/actions/workflows/${trimmedConfig.workflowFile}/dispatches"
            var activeInputs = inputs
            var retriedExtraInputsAfter422 = false

            val maxAttempts = 5
            for (attempt in 1..maxAttempts) {
                val body = json.encodeToString(GitHubWorkflowDispatchRequest(ref = trimmedConfig.branch, inputs = activeInputs))
                val req = apiRequest(url, trimmedConfig.token).post(body.toRequestBody(jsonMediaType)).build()
                var ok = false
                var code = 0
                var bodyStr = ""
                apiClient.newCall(req).execute().use { resp ->
                    ok = resp.isSuccessful
                    code = resp.code
                    if (!ok) bodyStr = resp.body?.string().orEmpty()
                }
                if (ok) return@runCatching Unit
                if (code == 404 && attempt < maxAttempts) {
                    delay(1500)
                    continue
                }
                if (code == 422 && bodyStr.contains("Unexpected inputs", ignoreCase = true) && attempt < maxAttempts) {
                    val rejectedKeys = extractUnexpectedInputKeys(bodyStr)
                    if (rejectedKeys.isNotEmpty()) {
                        activeInputs = activeInputs - rejectedKeys
                        continue
                    } else if (!retriedExtraInputsAfter422) {
                        retriedExtraInputsAfter422 = true
                        delay(1500)
                        continue
                    } else if ("plan_summary" in activeInputs || "reference_url" in activeInputs || "model_id" in activeInputs) {
                        activeInputs = activeInputs - "plan_summary" - "reference_url" - "model_id"
                        continue
                    } else if ("prompt" in activeInputs || "duration_sec" in activeInputs) {
                        activeInputs = activeInputs - "prompt" - "duration_sec"
                        continue
                    }
                }
                val hint = when (code) {
                    403 -> " (ensure GitHub token has 'workflow' & 'repo' scopes)"
                    404 -> " (workflow '${trimmedConfig.workflowFile}' not found on ${trimmedConfig.repoSlug()}@${trimmedConfig.branch}; run Bootstrap / Sync Engine)"
                    422 -> " (workflow_dispatch ref/inputs rejected)"
                    else -> ""
                }
                error("GitHub API $code on ${req.url.encodedPath}$hint: ${bodyStr.take(400)}")
            }
            Unit
        }
    }

    override suspend fun listWorkflowRuns(config: GitHubConfig, perPage: Int): Result<List<GitHubWorkflowRun>> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(config.isConfigured()) { "GitHub configuration incomplete." }
                val trimmedConfig = normalizeConfig(config)
                val workflowUrl =
                    "$API_BASE/repos/${trimmedConfig.owner}/${trimmedConfig.repo}/actions/workflows/${trimmedConfig.workflowFile}/runs?per_page=$perPage"
                val byWorkflow = runCatching {
                    executeJson<GitHubWorkflowRunsResponse>(apiRequest(workflowUrl, trimmedConfig.token).get().build()).workflowRuns
                }
                if (byWorkflow.isSuccess) {
                    byWorkflow.getOrThrow()
                } else {
                    val repoRunsUrl =
                        "$API_BASE/repos/${trimmedConfig.owner}/${trimmedConfig.repo}/actions/runs?per_page=$perPage"
                    executeJson<GitHubWorkflowRunsResponse>(apiRequest(repoRunsUrl, trimmedConfig.token).get().build()).workflowRuns
                }
            }
        }

    override suspend fun getRunJobs(config: GitHubConfig, runId: Long): Result<List<CloudJobStep>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val trimmedConfig = normalizeConfig(config)
                val url = "$API_BASE/repos/${trimmedConfig.owner}/${trimmedConfig.repo}/actions/runs/$runId/jobs"
                val resp = executeJson<GitHubJobsResponse>(apiRequest(url, trimmedConfig.token).get().build())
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

    override suspend fun getRunPrimaryJobLogs(config: GitHubConfig, runId: Long): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val trimmedConfig = normalizeConfig(config)
                val jobsUrl = "$API_BASE/repos/${trimmedConfig.owner}/${trimmedConfig.repo}/actions/runs/$runId/jobs"
                val jobsResp = executeJson<GitHubJobsResponse>(apiRequest(jobsUrl, trimmedConfig.token).get().build())
                val jobId = jobsResp.jobs.firstOrNull()?.id ?: error("No jobs found for run $runId")
                val logUrl = "$API_BASE/repos/${trimmedConfig.owner}/${trimmedConfig.repo}/actions/jobs/$jobId/logs"

                noRedirectClient.newCall(apiRequest(logUrl, trimmedConfig.token).get().build()).execute().use { resp ->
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

    override suspend fun downloadRunArtifact(
        config: GitHubConfig,
        runId: Long,
        jobId: String,
        destDir: File
    ): Result<ExtractedArtifactResult> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmedConfig = normalizeConfig(config)
            val url = "$API_BASE/repos/${trimmedConfig.owner}/${trimmedConfig.repo}/actions/runs/$runId/artifacts"
            val artifactsResp = executeJson<GitHubArtifactsResponse>(apiRequest(url, trimmedConfig.token).get().build())
            val nonExpired = artifactsResp.artifacts.filter { !it.expired }
            val targetArtifact = nonExpired.firstOrNull {
                it.name == "forge-render-$jobId"
            } ?: if (jobId.startsWith("manual_") || nonExpired.none { it.name.startsWith("forge-render-") }) {
                nonExpired.firstOrNull()
            } else {
                null
            } ?: error("No downloadable render artifact matching job '$jobId' found for run $runId.")

            destDir.mkdirs()
            destDir.listFiles()?.forEach { existing ->
                if (existing.isDirectory && existing.name == "qa_frames") {
                    existing.deleteRecursively()
                } else if (existing.extension.equals("mp4", ignoreCase = true) || existing.name == "artifact.zip") {
                    existing.delete()
                }
            }
            val zipFile = File(destDir, "artifact.zip")

            noRedirectClient.newCall(
                apiRequest(targetArtifact.archiveDownloadUrl, trimmedConfig.token).get().build()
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
            val trimmedConfig = normalizeConfig(config)
            val url = "$API_BASE/repos/${trimmedConfig.owner}/${trimmedConfig.repo}/actions/runs/$runId/cancel"
            executeRaw(apiRequest(url, trimmedConfig.token).post("".toRequestBody(null)).build())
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
                        fileName == "output.mp4" -> finalVideoPath = outTarget.absolutePath
                        fileName == "final_reel.mp4" && finalVideoPath == null ->
                            finalVideoPath = outTarget.absolutePath
                        fileName == "forge_final.mp4" && finalVideoPath == null ->
                            finalVideoPath = outTarget.absolutePath
                        fileName == "draft.mp4" || fileName == "forge_draft.mp4" ->
                            if (fallbackVideoPath == null) fallbackVideoPath = outTarget.absolutePath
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

    private suspend fun putFileViaContentsApi(
        config: GitHubConfig,
        repoPath: String,
        contentBytes: ByteArray,
        branch: String,
        message: String,
        retryOn404: Boolean = false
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
        val reqBody = json.encodeToString(
            GitHubPutContentRequest(
                message = message,
                content = Base64.getEncoder().encodeToString(contentBytes),
                branch = branch,
                sha = existingSha
            )
        )
        val maxAttempts = if (retryOn404) 3 else 1
        for (attempt in 1..maxAttempts) {
            val request = apiRequest(url, config.token).put(reqBody.toRequestBody(jsonMediaType)).build()
            var ok = false
            var code = 0
            var bodyStr = ""
            apiClient.newCall(request).execute().use { resp ->
                ok = resp.isSuccessful
                code = resp.code
                if (!ok) bodyStr = resp.body?.string().orEmpty()
            }
            if (ok) return
            if (retryOn404 && code == 404 && attempt < maxAttempts) {
                delay(500)
            } else {
                error("GitHub API $code on ${request.url.encodedPath}: ${bodyStr.take(400)}")
            }
        }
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
        private const val API_BASE = NetworkModule.GITHUB_API_BASE
        private const val MAX_ATTACHMENT_BYTES = 24L * 1024L * 1024L

        fun extractUnexpectedInputKeys(errorBody: String): Set<String> {
            val match = Regex("Unexpected inputs provided:\\s*\\[([^\\]]+)]", RegexOption.IGNORE_CASE)
                .find(errorBody) ?: return emptySet()
            return match.groupValues[1]
                .split(',')
                .map { it.trim().trim('"', '\'') }
                .filter { it.isNotBlank() }
                .toSet()
        }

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
