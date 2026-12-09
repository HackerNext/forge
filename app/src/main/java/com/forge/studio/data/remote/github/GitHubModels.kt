package com.forge.studio.data.remote.github

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class GitHubUserResponse(
    val id: Long = 0,
    val login: String = "",
    val name: String? = null
)

@Serializable
data class GitHubRepoResponse(
    val id: Long = 0,
    val name: String = "",
    @SerialName("full_name") val fullName: String = "",
    @SerialName("default_branch") val defaultBranch: String = "main",
    val private: Boolean = false
)

@Serializable
data class GitHubCreateRepoRequest(
    val name: String,
    val description: String = "Forge Cloud Render Engine",
    val private: Boolean = true,
    @SerialName("auto_init") val autoInit: Boolean = false
)

@Serializable
data class GitHubRefResponse(
    val ref: String = "",
    @SerialName("object") val obj: GitHubRefObject = GitHubRefObject()
)

@Serializable
data class GitHubRefObject(
    val sha: String = "",
    val type: String = ""
)

@Serializable
data class GitHubCommitResponse(
    val sha: String = "",
    val tree: GitHubTreeRef = GitHubTreeRef()
)

@Serializable
data class GitHubTreeRef(
    val sha: String = ""
)

@Serializable
data class GitHubGitTreeResponse(
    val sha: String = "",
    val tree: List<GitHubTreeNode> = emptyList(),
    val truncated: Boolean = false
)

@Serializable
data class GitHubTreeNode(
    val path: String = "",
    val mode: String = "",
    val type: String = "",
    val sha: String = "",
    val size: Long = 0L
)

@Serializable
data class GitHubBlobResponse(
    val sha: String = "",
    val content: String = "",
    val encoding: String = ""
)

@Serializable
data class GitHubSecretsListResponse(
    @SerialName("total_count") val totalCount: Int = 0,
    val secrets: List<GitHubSecretMeta> = emptyList()
)

@Serializable
data class GitHubSecretMeta(
    val name: String = ""
)

@Serializable
data class GitHubBlobRequest(
    val content: String,
    val encoding: String = "utf-8"
)

@Serializable
data class GitHubShaResponse(
    val sha: String = ""
)

@Serializable
data class GitHubTreeEntryRequest(
    val path: String,
    val mode: String = "100644",
    val type: String = "blob",
    val sha: String
)

@Serializable
data class GitHubCreateTreeRequest(
    @SerialName("base_tree") val baseTree: String? = null,
    val tree: List<GitHubTreeEntryRequest>
)

@Serializable
data class GitHubCreateCommitRequest(
    val message: String,
    val tree: String,
    val parents: List<String>
)

@Serializable
data class GitHubContentFileResponse(
    val name: String = "",
    val path: String = "",
    val sha: String = ""
)

@Serializable
data class GitHubPutContentRequest(
    val message: String,
    val content: String,
    val branch: String,
    val sha: String? = null
)

@Serializable
data class GitHubWorkflowDispatchRequest(
    val ref: String,
    val inputs: Map<String, String>
)

@Serializable
data class GitHubWorkflowRunsResponse(
    @SerialName("total_count") val totalCount: Int = 0,
    @SerialName("workflow_runs") val workflowRuns: List<GitHubWorkflowRun> = emptyList()
)

@Serializable
data class GitHubWorkflowRun(
    val id: Long,
    val name: String? = null,
    @SerialName("display_title") val displayTitle: String? = null,
    val status: String = "",
    val conclusion: String? = null,
    @SerialName("html_url") val htmlUrl: String = "",
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
    @SerialName("head_branch") val headBranch: String? = null
)

@Serializable
data class GitHubJobsResponse(
    @SerialName("total_count") val totalCount: Int = 0,
    val jobs: List<GitHubJob> = emptyList()
)

@Serializable
data class GitHubJob(
    val id: Long,
    val name: String = "",
    val status: String = "",
    val conclusion: String? = null,
    val steps: List<GitHubStep> = emptyList()
)

@Serializable
data class GitHubStep(
    val name: String = "",
    val status: String = "",
    val conclusion: String? = null,
    val number: Int = 0
)

@Serializable
data class GitHubArtifactsResponse(
    @SerialName("total_count") val totalCount: Int = 0,
    val artifacts: List<GitHubArtifact> = emptyList()
)

@Serializable
data class GitHubArtifact(
    val id: Long,
    val name: String = "",
    @SerialName("size_in_bytes") val sizeInBytes: Long = 0L,
    @SerialName("archive_download_url") val archiveDownloadUrl: String = "",
    val expired: Boolean = false
)

data class RepoVerificationResult(
    val repoFullName: String,
    val defaultBranch: String,
    val hasRenderWorkflow: Boolean,
    val hasForgeAgentPy: Boolean,
    val hasEnginePackageJson: Boolean,
    val armedSecretNames: Set<String>,
    val recentRunsCount: Int,
    val authenticatedUser: String = "",
    val repoExists: Boolean = true
)

data class ExtractedArtifactResult(
    val videoPath: String?,
    val framePaths: List<String>,
    val qaReportJson: String?,
    val storyboardJson: String?,
    val reportJson: String?,
    val probeJson: String?,
    val diagnosticsJson: String?,
    val logs: Map<String, String>
)
