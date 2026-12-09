package com.forge.studio

import com.forge.studio.data.templates.BuiltInSkills
import com.forge.studio.domain.model.PipelineStage
import com.forge.studio.domain.model.CloudRunStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillVaultTest {

    @Test
    fun `four production skills are pre-seeded on startup`() {
        val skills = BuiltInSkills.preSeededSkills()
        val slugs = skills.map { it.slug }.toSet()
        assertEquals(4, skills.size)
        assertTrue("remotion-motion-craft" in slugs)
        assertTrue("autonomous-director-assets" in slugs)
        assertTrue("ffmpeg-roughcut-audio" in slugs)
        assertTrue("visual-qa-loop" in slugs)
        assertTrue(skills.all { it.enabled && it.skillMarkdown().isNotBlank() })
    }

    @Test
    fun `yaml frontmatter parser extracts name and description`() {
        val md = """
            ---
            name: custom-kinetic-pack
            description: Enforces bouncy spring physics and safe zones.
            ---
            # Details
        """.trimIndent()
        val (name, desc) = BuiltInSkills.parseYamlFrontmatter(md)
        assertEquals("custom-kinetic-pack", name)
        assertEquals("Enforces bouncy spring physics and safe zones.", desc)
    }

    @Test
    fun `pipeline stage mapper tracks all five workflow steps`() {
        assertEquals(PipelineStage.PLANNING, PipelineStage.fromStepName("Step 1: Vision & Planning", CloudRunStatus.IN_PROGRESS))
        assertEquals(PipelineStage.VOICE_BROLL, PipelineStage.fromStepName("Step 2: Voice & Assets", CloudRunStatus.IN_PROGRESS))
        assertEquals(PipelineStage.FFMPEG_CUT, PipelineStage.fromStepName("Step 3: FFmpeg Rough-Cut & Audio Mix", CloudRunStatus.IN_PROGRESS))
        assertEquals(PipelineStage.REMOTION_RENDER, PipelineStage.fromStepName("Step 4: Remotion Codegen & Render", CloudRunStatus.IN_PROGRESS))
        assertEquals(PipelineStage.VISUAL_QA, PipelineStage.fromStepName("Step 5: Self-Verification QA Loop", CloudRunStatus.IN_PROGRESS))
        assertEquals(PipelineStage.DONE, PipelineStage.fromStepName("Upload Final Render Artifacts", CloudRunStatus.COMPLETED_SUCCESS))
    }
}
