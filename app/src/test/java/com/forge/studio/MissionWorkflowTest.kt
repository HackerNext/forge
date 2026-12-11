package com.forge.studio

import com.forge.studio.data.remote.github.GitHubActionsClient
import com.forge.studio.data.remote.llm.GeminiLlmClient
import com.forge.studio.data.remote.llm.OnDeviceGeminiService
import com.forge.studio.data.templates.CloudEngineTemplates
import com.forge.studio.domain.engine.HumanErrorFormatter
import com.forge.studio.domain.engine.ParsedComposerInput
import com.forge.studio.domain.engine.ProjectLifecycle
import com.forge.studio.domain.engine.SlashCommandKind
import com.forge.studio.domain.engine.SlashCommandParser
import com.forge.studio.domain.model.DirectorPlanArtifact
import com.forge.studio.domain.model.LearnedRule
import com.forge.studio.domain.model.MissionStatus
import com.forge.studio.domain.model.PlanBeat
import com.forge.studio.domain.model.PlanCharacter
import com.forge.studio.domain.model.RenderStack
import com.forge.studio.domain.model.ResearchBriefArtifact
import com.forge.studio.domain.model.ResearchFact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MissionWorkflowTest {

    @Test
    fun `slash command parser matches palette and parses commands`() {
        assertTrue(SlashCommandParser.shouldShowPalette("/"))
        assertTrue(SlashCommandParser.shouldShowPalette("/gr"))
        assertFalse(SlashCommandParser.shouldShowPalette("/grill-me dark history"))
        assertFalse(SlashCommandParser.shouldShowPalette("normal prompt"))

        val grill = SlashCommandParser.parse("/grill-me Lost city of Z")
        assertTrue(grill is ParsedComposerInput.Slash)
        assertEquals(SlashCommandKind.GRILL_ME, (grill as ParsedComposerInput.Slash).kind)
        assertEquals("Lost city of Z", grill.argument)

        val btw = SlashCommandParser.parse("/btw how many beats?")
        assertEquals(SlashCommandKind.BTW, (btw as ParsedComposerInput.Slash).kind)
        assertEquals("how many beats?", btw.argument)

        val plain = SlashCommandParser.parse("Make a noir detective reel")
        assertTrue(plain is ParsedComposerInput.PlainPrompt)
    }

    @Test
    fun `human error formatter extracts clean message and never exposes raw json`() {
        val rawGeminiError = """
            Gemini API 429: {
              "error": {
                "code": 429,
                "message": "Resource has been exhausted (e.g. check quota).",
                "status": "RESOURCE_EXHAUSTED"
              }
            }
        """.trimIndent()

        val formatted = HumanErrorFormatter.formatRawMessage(rawGeminiError)
        assertEquals("Rate limit reached", formatted.title)
        assertFalse(formatted.message.contains("{"))
        assertFalse(formatted.message.contains("RESOURCE_EXHAUSTED"))

        val missingKey = HumanErrorFormatter.formatRawMessage("Gemini API key is missing.")
        assertTrue(missingKey.openSettingsSuggested)
    }

    @Test
    fun `forkMission clones brief and plan while resetting render state`() {
        val brief = ResearchBriefArtifact(
            topic = "Great Molasses Flood",
            summary = "In 1919, a 2.3 million gallon tank burst in Boston.",
            facts = listOf(ResearchFact("Date", "January 15, 1919"))
        )
        val plan = DirectorPlanArtifact(
            title = "Molasses Flood",
            selectedStack = RenderStack.COMIC_2D,
            characters = listOf(PlanCharacter("Witness", "Lead", "Wool coat, flat cap")),
            beats = listOf(
                PlanBeat(index = 0, narrationOrDialogue = "Boston shook at noon.", shotFraming = "Wide", cameraMotion = "zoom_in")
            ),
            isLocked = true
        )
        val original = CloudEngineTemplates.createStarterProject("Molasses Flood").copy(
            renderStack = RenderStack.COMIC_2D,
            researchBrief = brief,
            planArtifact = plan,
            activeVideoPath = "/tmp/old_video.mp4",
            missionStatus = MissionStatus.DONE
        )

        val forked = ProjectLifecycle.forkMission(original, targetStack = RenderStack.THREEJS_3D)
        assertNotEquals(original.id, forked.id)
        assertEquals(RenderStack.THREEJS_3D, forked.renderStack)
        assertEquals(null, forked.activeVideoPath)
        assertTrue(forked.renderJobs.isEmpty())
        assertEquals(brief.summary, forked.researchBrief?.summary)
        assertEquals(1, forked.planArtifact?.beats?.size)
        assertEquals(RenderStack.THREEJS_3D, forked.planArtifact?.selectedStack)
        assertFalse(forked.planArtifact?.isLocked ?: true)
    }

    @Test
    fun `compact plan summary injects locked beats and active learned rules`() {
        val plan = DirectorPlanArtifact(
            title = "Subway Ghost",
            selectedStack = RenderStack.COMIC_2D,
            characters = listOf(PlanCharacter("Mara", "Lead", "Dark trenchcoat")),
            beats = listOf(PlanBeat(0, "Hook", "The last train never stopped.", "narrator", "Close-up", "zoom_in", "impact"))
        )
        val rules = listOf(
            LearnedRule(title = "Short Lines", ruleText = "Keep every beat under 9 words", enabled = true),
            LearnedRule(title = "Disabled Rule", ruleText = "Should not appear", enabled = false)
        )

        val summary = plan.toCompactSummary(rules)
        assertTrue(summary.contains("Subway Ghost"))
        assertTrue(summary.contains("2D Comic"))
        assertTrue(summary.contains("Keep every beat under 9 words"))
        assertFalse(summary.contains("Should not appear"))
    }

    @Test
    fun `gemini free tier fallback list matches required order`() {
        val expected = listOf(
            "gemini-4-hydrogen",
            "gemini-3.8-flash",
            "gemini-3.6-flash",
            "gemini-3.5-flash-lite"
        )
        assertEquals(expected, OnDeviceGeminiService.FREE_TIER_FALLBACK_MODELS)
        assertEquals(expected, GeminiLlmClient.FALLBACK_MODELS)
    }

    @Test
    fun `unexpected github workflow inputs parser extracts rejected keys`() {
        val body = """{"message":"Unexpected inputs provided: [plan_summary, model_id]","status":"422"}"""
        val keys = GitHubActionsClient.extractUnexpectedInputKeys(body)
        assertEquals(setOf("plan_summary", "model_id"), keys)
    }
}
