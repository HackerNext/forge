package com.forge.studio

import com.forge.studio.data.templates.CloudEngineTemplates
import com.forge.studio.domain.engine.ProjectLifecycle
import com.forge.studio.domain.model.AgentPhase
import com.forge.studio.domain.model.AttachmentKind
import com.forge.studio.domain.model.CloudRenderJob
import com.forge.studio.domain.model.CloudRunStatus
import com.forge.studio.domain.model.DirectorMode
import com.forge.studio.domain.model.ExecutionMode
import com.forge.studio.domain.model.GrillQaEntry
import com.forge.studio.domain.model.GrillSession
import com.forge.studio.domain.model.LearnedRule
import com.forge.studio.domain.model.MediaAttachment
import com.forge.studio.domain.model.MissionStatus
import com.forge.studio.domain.model.RenderStack
import com.forge.studio.domain.model.VideoAspectRatio
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ProjectLifecycleTest {

    @Test
    fun `isReelCompletedOrFailed detects completed and failed reels`() {
        val draft = CloudEngineTemplates.createStarterProject("Draft")
        assertFalse(ProjectLifecycle.isReelCompletedOrFailed(draft, AgentPhase.IDLE))

        assertTrue(ProjectLifecycle.isReelCompletedOrFailed(draft, AgentPhase.COMPLETED))
        assertTrue(ProjectLifecycle.isReelCompletedOrFailed(draft, AgentPhase.ERROR))

        val staleDraft = draft.copy(activeVideoPath = "/tmp/final_reel.mp4")
        assertFalse(ProjectLifecycle.isReelCompletedOrFailed(staleDraft, AgentPhase.IDLE))

        val tempVideo = Files.createTempFile("forge_lifecycle_reel_", ".mp4").toFile().apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
            deleteOnExit()
        }
        val completedLegacy = draft.copy(
            missionStatus = MissionStatus.DONE,
            activeVideoPath = tempVideo.absolutePath
        )
        assertTrue(ProjectLifecycle.isReelCompletedOrFailed(completedLegacy, AgentPhase.IDLE))

        val completedJob = draft.copy(
            missionStatus = MissionStatus.DONE,
            activeVideoPath = tempVideo.absolutePath,
            renderJobs = listOf(
                CloudRenderJob(
                    jobId = "j0",
                    projectId = draft.id,
                    status = CloudRunStatus.COMPLETED_SUCCESS,
                    localVideoPath = tempVideo.absolutePath
                )
            )
        )
        assertTrue(ProjectLifecycle.isReelCompletedOrFailed(completedJob, AgentPhase.IDLE))

        val failedMission = draft.copy(missionStatus = MissionStatus.FAILED)
        assertTrue(ProjectLifecycle.isReelCompletedOrFailed(failedMission, AgentPhase.IDLE))

        val failedJob = draft.copy(
            renderJobs = listOf(
                CloudRenderJob(
                    jobId = "j1",
                    projectId = draft.id,
                    status = CloudRunStatus.COMPLETED_FAILURE
                )
            )
        )
        assertTrue(ProjectLifecycle.isReelCompletedOrFailed(failedJob, AgentPhase.IDLE))

        val runningJob = draft.copy(
            renderJobs = listOf(
                CloudRenderJob(
                    jobId = "j2",
                    projectId = draft.id,
                    status = CloudRunStatus.IN_PROGRESS
                )
            )
        )
        assertFalse(ProjectLifecycle.isReelCompletedOrFailed(runningJob, AgentPhase.IDLE))

        val foreignJob = draft.copy(
            renderJobs = listOf(
                CloudRenderJob(
                    jobId = "j3",
                    projectId = "other_mission",
                    status = CloudRunStatus.COMPLETED_SUCCESS,
                    localVideoPath = tempVideo.absolutePath
                )
            )
        )
        assertFalse(ProjectLifecycle.isReelCompletedOrFailed(foreignJob, AgentPhase.IDLE))
    }

    @Test
    fun `createProjectFromCurrentSpecs creates distinct new project preserving video preferences`() {
        val source = CloudEngineTemplates.createStarterProject(
            name = "Old Completed Reel",
            aspectRatio = VideoAspectRatio.LANDSCAPE_16_9,
            fps = 60,
            durationSec = 45
        ).copy(
            directorMode = DirectorMode.FOOTAGE_ASSETS,
            voiceId = "en-GB-SoniaNeural",
            activeVideoPath = "/tmp/old.mp4"
        )

        val fresh = ProjectLifecycle.createProjectFromCurrentSpecs(
            source = source,
            prompt = "product tour for new headphones"
        )

        assertNotEquals(source.id, fresh.id)
        assertEquals("Product tour for new headphones", fresh.name)
        assertEquals(VideoAspectRatio.LANDSCAPE_16_9, fresh.aspectRatio)
        assertEquals(60, fresh.fps)
        assertEquals(45, fresh.durationSec)
        assertEquals("en-GB-SoniaNeural", fresh.voiceId)
        assertEquals(null, fresh.activeVideoPath)
        assertTrue(fresh.renderJobs.isEmpty())

        val longTitle = ProjectLifecycle.deriveProjectTitleFromPrompt(
            "Explain why automated cloud video pipelines save hours for indie creators every week"
        )
        assertTrue(longTitle.length <= 36)
        assertTrue(longTitle.startsWith("Explain"))
    }

    @Test
    fun `deleting last remaining completed project replaces it with clean starter`() {
        val completed = CloudEngineTemplates.createStarterProject("Finished Reel")
            .copy(activeVideoPath = "/tmp/done.mp4")

        val outcome = ProjectLifecycle.deleteProjectFromList(
            projects = listOf(completed),
            activeProjectId = completed.id,
            deleteId = completed.id
        )

        assertTrue(outcome.createdFallbackStarter)
        assertEquals(1, outcome.remainingProjects.size)
        assertNotEquals(completed.id, outcome.nextActiveProject.id)
        assertEquals("New Reel", outcome.nextActiveProject.name)
        assertEquals(null, outcome.nextActiveProject.activeVideoPath)
    }

    @Test
    fun `deleting one of multiple projects selects next remaining project`() {
        val p1 = CloudEngineTemplates.createStarterProject("First")
        val p2 = CloudEngineTemplates.createStarterProject("Second")

        val outcome = ProjectLifecycle.deleteProjectFromList(
            projects = listOf(p1, p2),
            activeProjectId = p1.id,
            deleteId = p1.id
        )

        assertFalse(outcome.createdFallbackStarter)
        assertEquals(listOf(p2), outcome.remainingProjects)
        assertEquals(p2.id, outcome.nextActiveProject.id)
    }

    @Test
    fun `groupProjectFilesIntoFolders organizes workspace attachments and renders cleanly`() {
        val tempDir = Files.createTempDirectory("forge_folder_test_").toFile().apply { deleteOnExit() }
        val renderVideo = File(tempDir, "final_reel.mp4").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
            deleteOnExit()
        }
        val qaFrame = File(tempDir, "frame_50.png").apply {
            writeBytes(byteArrayOf(5, 6, 7))
            deleteOnExit()
        }

        val starter = CloudEngineTemplates.createStarterProject("Folder Test")
        val project = starter.copy(
            missionStatus = MissionStatus.DONE,
            attachments = listOf(
                MediaAttachment(
                    displayName = "clip.mp4",
                    repoRelativePath = "public/staging/clip.mp4",
                    localFilePath = "/tmp/clip.mp4",
                    mimeType = "video/mp4",
                    kind = AttachmentKind.VIDEO,
                    sizeBytes = 2048L
                )
            ),
            renderJobs = listOf(
                CloudRenderJob(
                    jobId = "j_folder",
                    projectId = starter.id,
                    runId = 77L,
                    status = CloudRunStatus.COMPLETED_SUCCESS,
                    localVideoPath = renderVideo.absolutePath,
                    localFramePaths = listOf(qaFrame.absolutePath)
                )
            ),
            activeVideoPath = renderVideo.absolutePath
        )

        val groups = ProjectLifecycle.groupProjectFilesIntoFolders(project)
        val folderNames = groups.map { it.folderName }

        assertTrue("src/" in folderNames)
        assertTrue("public/" in folderNames)
        assertTrue("ffmpeg/" in folderNames)
        assertTrue("renders/" in folderNames)
        assertTrue("config/" in folderNames)

        val publicFiles = groups.first { it.folderName == "public/" }.items.map { it.name }
        assertTrue("staging/clip.mp4" in publicFiles)

        val renderFiles = groups.first { it.folderName == "renders/" }.items.map { it.name }
        assertTrue("final_reel.mp4" in renderFiles)
        assertTrue("frame_50.png" in renderFiles)

        val failedGroups = ProjectLifecycle.groupProjectFilesIntoFolders(
            project.copy(missionStatus = MissionStatus.FAILED)
        )
        assertFalse("renders/" in failedGroups.map { it.folderName })

        val staleDraftGroups = ProjectLifecycle.groupProjectFilesIntoFolders(
            starter.copy(activeVideoPath = renderVideo.absolutePath)
        )
        assertFalse("renders/" in staleDraftGroups.map { it.folderName })
    }

    @Test
    fun `grill brief and cloud dispatch bundle preserve topic and answers without duplication`() {
        val starter = CloudEngineTemplates.createStarterProject("New Mission").copy(
            renderStack = RenderStack.COMIC_2D,
            originalTopic = "How the Library of Alexandria burned",
            lastPrompt = "How the Library of Alexandria burned",
            grillSession = GrillSession(
                topic = "How the Library of Alexandria burned",
                history = listOf(
                    GrillQaEntry("Hook", "Which hook?", "Start inside the burning scroll vault", skipped = false),
                    GrillQaEntry("Pacing", "Cut cadence?", "Skipped", skipped = true),
                    GrillQaEntry("Voice Tone", "Tone?", "Urgent cinematic baritone", skipped = false)
                ),
                isAligned = true,
                alignmentSummary = "Fast dark-history cut opening inside the scroll vault."
            )
        )
        val rules = listOf(
            LearnedRule(title = "Short captions", ruleText = "Keep captions under 4 words")
        )
        val history = ProjectLifecycle.resolveEffectiveGrillHistory(starter)
        val brief = ProjectLifecycle.buildCombinedGrillBrief(
            topic = starter.originalTopic,
            history = history,
            alignmentSummary = starter.grillSession!!.alignmentSummary
        )
        assertTrue(brief.contains("Topic: How the Library of Alexandria burned"))
        assertTrue(brief.contains("Start inside the burning scroll vault"))
        assertTrue(brief.contains("Urgent cinematic baritone"))
        assertFalse(brief.contains("Cut cadence?"))

        val planSummary = ProjectLifecycle.buildCloudPlanSummary(starter, rules, starter.originalTopic)
        val dispatchPrompt = ProjectLifecycle.buildCloudDispatchPrompt(starter, starter.originalTopic, planSummary)
        assertTrue(dispatchPrompt.contains("Start inside the burning scroll vault"))
        assertTrue(dispatchPrompt.contains("Keep captions under 4 words"))
        // Ensure the Creative Direction block is not duplicated inside dispatchPrompt
        assertEquals(1, dispatchPrompt.split("Creative Direction (/grill-me Q&A):").size - 1)

        val (textFiles, _) = CloudEngineTemplates.buildMissionDispatchBundle(
            workspaceDir = "work",
            enabledSkills = emptyList(),
            brandKit = com.forge.studio.domain.model.BrandKit(),
            learnedRules = rules,
            jobId = "fg_test",
            project = starter.copy(grillSession = null, grillHistory = history, grillAlignmentSummary = starter.grillSession!!.alignmentSummary),
            topic = dispatchPrompt,
            planArtifact = null,
            researchBrief = null,
            executionMode = ExecutionMode.FAST
        )
        val spec = Json.parseToJsonElement(textFiles["work/job_spec.json"]!!).jsonObject
        assertEquals("How the Library of Alexandria burned", spec["topic"]!!.jsonPrimitive.content)
        assertEquals(dispatchPrompt, spec["prompt"]!!.jsonPrimitive.content)
        val specPlanSummary = spec["plan_summary"]!!.jsonPrimitive.content
        assertEquals(1, specPlanSummary.split("Creative Direction (/grill-me Q&A):").size - 1)
    }
}
