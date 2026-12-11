package com.forge.studio.domain.engine

enum class SlashCommandKind(
    val command: String,
    val summary: String,
    val takesArgs: Boolean,
    val placeholderHint: String
) {
    GRILL_ME("/grill-me", "Interactive interview on hook, style, character & pacing", true, "topic or leave blank"),
    RESEARCH("/research", "Grounded facts, timelines, era visuals & viral hooks", true, "topic to research"),
    PLAN("/plan", "Draft Character Bible, shot-by-shot beats & framing", true, "instructions or notes"),
    BTW("/btw", "Quick side question without altering the thread", true, "ask anything"),
    LEARN("/learn", "Extract feedback into a persistent director rule", true, "preference or rule"),
    FORK("/fork", "Clone mission into a new thread for another stack", false, "optional new title"),
    FAST("/fast", "Skip plan review and dispatch straight to cloud", true, "prompt to render"),
    GOAL("/goal", "Autonomous end-to-end research, plan & render", true, "goal prompt")
}

sealed class ParsedComposerInput {
    data class Slash(val kind: SlashCommandKind, val argument: String) : ParsedComposerInput()
    data class PlainPrompt(val text: String) : ParsedComposerInput()
}

object SlashCommandParser {

    fun allCommands(): List<SlashCommandKind> = SlashCommandKind.entries

    fun matchingCommands(rawInput: String): List<SlashCommandKind> {
        val trimmed = rawInput.trimStart()
        if (!trimmed.startsWith("/")) return emptyList()
        val token = trimmed.substringBefore(' ').lowercase()
        return SlashCommandKind.entries.filter { it.command.startsWith(token) }
    }

    fun shouldShowPalette(rawInput: String): Boolean {
        val trimmed = rawInput.trimStart()
        if (!trimmed.startsWith("/")) return false
        return !trimmed.contains(' ') && matchingCommands(rawInput).isNotEmpty()
    }

    fun parse(rawInput: String): ParsedComposerInput {
        val trimmed = rawInput.trim()
        if (!trimmed.startsWith("/")) {
            return ParsedComposerInput.PlainPrompt(trimmed)
        }
        val cmdToken = trimmed.substringBefore(' ').lowercase()
        val arg = trimmed.substringAfter(' ', missingDelimiterValue = "").trim()
        val match = SlashCommandKind.entries.firstOrNull { it.command == cmdToken }
            ?: return ParsedComposerInput.PlainPrompt(trimmed)
        return ParsedComposerInput.Slash(match, arg)
    }
}
