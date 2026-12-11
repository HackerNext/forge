package com.forge.studio.domain.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

data class FormattedUserError(
    val title: String,
    val message: String,
    val suggestion: String = "",
    val openSettingsSuggested: Boolean = false
)

/**
 * Translates raw API/JSON/network failures into calm, human-readable editorial error cards.
 * Never surfaces raw truncated JSON to the UI.
 */
object HumanErrorFormatter {

    private val json = Json { ignoreUnknownKeys = true }

    fun format(throwable: Throwable?): FormattedUserError {
        val raw = collectMessages(throwable)
        return formatRawMessage(raw, throwable)
    }

    fun formatRawMessage(rawMessage: String, throwable: Throwable? = null): FormattedUserError {
        val trimmed = rawMessage.trim()
        val lower = trimmed.lowercase()

        if (lower.contains("api key is missing") || lower.contains("missing gemini api key")) {
            return FormattedUserError(
                title = "Gemini API key needed",
                message = "Add your Gemini API key to run on-device research, grilling, and planning.",
                suggestion = "Open Settings to paste your Gemini API key.",
                openSettingsSuggested = true
            )
        }

        if (lower.contains("github configuration incomplete") ||
            lower.contains("github token") && lower.contains("required")
        ) {
            return FormattedUserError(
                title = "GitHub connection needed",
                message = "Connect your GitHub personal access token before dispatching cloud renders.",
                suggestion = "Open Settings and add a token with repo and workflow permissions.",
                openSettingsSuggested = true
            )
        }

        val parsedJsonMsg = extractJsonErrorMessage(trimmed)
        val cleanCore = (parsedJsonMsg ?: stripHttpPrefix(trimmed))
            .replace(Regex("\\s+"), " ")
            .trim()
        val coreLower = cleanCore.lowercase()

        if (throwable is SocketTimeoutException || "timeout" in lower || "timed out" in lower) {
            return FormattedUserError(
                title = "Request timed out",
                message = "The upstream service took too long to respond.",
                suggestion = "Check your connection and retry in a moment."
            )
        }

        if (throwable is UnknownHostException ||
            "unable to resolve host" in lower ||
            "unknownhostexception" in lower ||
            (throwable is IOException && ("network" in lower || "connect" in lower || "reset" in lower))
        ) {
            return FormattedUserError(
                title = "Network unreachable",
                message = "Could not reach the API endpoint from this device.",
                suggestion = "Verify Wi-Fi or cellular connectivity and try again."
            )
        }

        if ("http 401" in lower || "api 401" in lower || "invalid api key" in coreLower ||
            "api key not valid" in coreLower || "bad credentials" in coreLower
        ) {
            val isGitHub = "github" in lower
            return FormattedUserError(
                title = if (isGitHub) "GitHub token rejected" else "Gemini API key invalid",
                message = if (isGitHub) {
                    "Your GitHub personal access token was rejected or expired."
                } else {
                    "Google rejected your Gemini API key."
                },
                suggestion = "Update the credential in Settings and try again.",
                openSettingsSuggested = true
            )
        }

        if ("http 403" in lower || "api 403" in lower || "permission" in coreLower || "forbidden" in coreLower) {
            val isGitHub = "github" in lower || "workflow" in lower
            return FormattedUserError(
                title = if (isGitHub) "GitHub permission denied" else "Access denied",
                message = if (isGitHub) {
                    "Your token needs both repo and workflow permissions to dispatch renders."
                } else {
                    cleanCore.ifBlank { "The API key does not have permission for this request." }
                },
                suggestion = if (isGitHub) "Check token scopes in GitHub Settings." else "Verify your key quota and billing tier.",
                openSettingsSuggested = isGitHub
            )
        }

        if ("http 429" in lower || "api 429" in lower || "quota" in coreLower ||
            "rate limit" in coreLower || "resource_exhausted" in coreLower
        ) {
            return FormattedUserError(
                title = "Rate limit reached",
                message = "Free-tier Gemini quota is temporarily exhausted across fallback models.",
                suggestion = "Wait 30–60 seconds or switch models using the Model pill."
            )
        }

        if ("http 404" in lower || "api 404" in lower) {
            val isWorkflow = "workflow" in lower || "actions" in lower || "github" in lower
            return FormattedUserError(
                title = if (isWorkflow) "Cloud workflow not found" else "Model unavailable",
                message = if (isWorkflow) {
                    "The workflow file was not found in the configured repository."
                } else {
                    "The requested Gemini model is unavailable for this API key."
                },
                suggestion = if (isWorkflow) {
                    "Check repository owner/name or run Engine Sync in Settings."
                } else {
                    "Switch to 3.8 Flash in the Model pill or check your API key."
                },
                openSettingsSuggested = isWorkflow
            )
        }

        if ("http 422" in lower || "api 422" in lower) {
            return FormattedUserError(
                title = "Workflow inputs rejected",
                message = "The remote GitHub workflow rejected one or more dispatch parameters.",
                suggestion = "Run Engine Sync in Settings to update forge-render.yml."
            )
        }

        if ("http 500" in lower || "http 502" in lower || "http 503" in lower || "http 504" in lower) {
            return FormattedUserError(
                title = "Service temporarily unavailable",
                message = "The remote AI or GitHub server returned a temporary error.",
                suggestion = "Please retry in a few seconds."
            )
        }

        val sanitized = sanitizePlainText(cleanCore)
        return FormattedUserError(
            title = "Something went wrong",
            message = sanitized.ifBlank { "The operation could not be completed." },
            suggestion = "Review your inputs or Settings and try again."
        )
    }

    internal fun extractJsonErrorMessage(raw: String): String? {
        val jsonStart = raw.indexOf('{')
        if (jsonStart < 0) return null
        val jsonEnd = raw.lastIndexOf('}')
        if (jsonEnd <= jsonStart) return null
        val slice = raw.substring(jsonStart, jsonEnd + 1)
        val root = runCatching { json.parseToJsonElement(slice) as? JsonObject }.getOrNull() ?: return null

        val errObj = root["error"] as? JsonObject
        if (errObj != null) {
            val msg = errObj["message"]?.jsonPrimitive?.contentOrNull?.trim()
            if (!msg.isNullOrBlank()) return msg
        }

        val topMsg = root["message"]?.jsonPrimitive?.contentOrNull?.trim()
        if (!topMsg.isNullOrBlank()) return topMsg

        val errorsArr = root["errors"] as? JsonArray
        val firstErr = errorsArr?.firstOrNull()
        if (firstErr is JsonObject) {
            val nested = firstErr["message"]?.jsonPrimitive?.contentOrNull?.trim()
            if (!nested.isNullOrBlank()) return nested
        }
        return null
    }

    private fun stripHttpPrefix(raw: String): String {
        val withoutPrefix = raw
            .replace(Regex("^(?:Gemini|GitHub|OpenAI|Anthropic) API \\d{3}[^:]*:\\s*", RegexOption.IGNORE_CASE), "")
            .trim()
        val braceIdx = withoutPrefix.indexOf('{')
        return if (braceIdx > 0) {
            withoutPrefix.substring(0, braceIdx).trim()
        } else {
            withoutPrefix
        }
    }

    private fun sanitizePlainText(text: String): String {
        val noJsonTail = text.replace(Regex("\\{[\\s\\S]*\\}$"), "").trim()
        val candidate = noJsonTail.ifBlank { text }
        return candidate
            .replace(Regex("[\\r\\n]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(240)
    }

    private fun collectMessages(throwable: Throwable?): String {
        if (throwable == null) return ""
        val parts = mutableListOf<String>()
        var curr: Throwable? = throwable
        var depth = 0
        while (curr != null && depth < 6) {
            val msg = curr.message?.trim()
            if (!msg.isNullOrBlank() && msg !in parts) parts += msg
            curr = curr.cause
            depth++
        }
        return parts.joinToString(" | ")
    }
}
