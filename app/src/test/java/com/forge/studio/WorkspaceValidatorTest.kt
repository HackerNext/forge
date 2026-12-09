package com.forge.studio

import com.forge.studio.data.templates.CloudEngineTemplates
import com.forge.studio.domain.engine.WorkspaceValidator
import com.forge.studio.domain.model.WorkspaceFile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceValidatorTest {

    @Test
    fun `starter workspace passes static validation`() {
        val project = CloudEngineTemplates.createStarterProject("Test Launch")
        val report = WorkspaceValidator.validate(project)
        assertTrue("Expected starter project to pass validation: ${report.formatSummary()}", report.passed)
        assertTrue(report.detectedCompositionIds.contains("Main"))
    }

    @Test
    fun `unbalanced TSX braces fail static validation`() {
        val project = CloudEngineTemplates.createStarterProject("Broken TSX")
        val broken = project.files.map {
            if (it.path == "src/MainVideo.tsx") {
                WorkspaceFile(it.path, "export const Bad = () => { return (<div>hello</div>; };")
            } else it
        }
        val report = WorkspaceValidator.validate(project.copy(files = broken))
        assertFalse(report.passed)
        assertTrue(report.issues.any { it.file == "src/MainVideo.tsx" })
    }

    @Test
    fun `template literal dollar braces inside strings are handled safely`() {
        val code = """
            export const Demo = () => {
              const label = `frame_${'$'}{1 + 2}`;
              const strWithParen = "hello ) world";
              return <div>{label}{strWithParen}</div>;
            };
        """.trimIndent()
        val result = WorkspaceValidator.checkBalancedDelimiters(code)
        assertTrue("Expected balanced delimiters, got: $result", result == null)
    }

    @Test
    fun `browser-incompatible node imports in src fail validation`() {
        val project = CloudEngineTemplates.createStarterProject("Node Import Test")
        val badFiles = project.files.map {
            if (it.path == "src/MainVideo.tsx") {
                WorkspaceFile(it.path, "import fs from 'node:fs';\nexport const X = () => null;")
            } else it
        }
        val report = WorkspaceValidator.validate(project.copy(files = badFiles))
        assertFalse(report.passed)
        assertTrue(report.issues.any { it.message.contains("Node module") })
    }

    @Test
    fun `invalid ffmpeg speed factor fails validation`() {
        val project = CloudEngineTemplates.createStarterProject("Bad FFmpeg")
        val badJson = """{ "speedFactor": 9.5, "trimStartSec": 0.0 }"""
        val nextFiles = project.files.map {
            if (it.path == "ffmpeg/pipeline.json") WorkspaceFile(it.path, badJson) else it
        }
        val report = WorkspaceValidator.validate(project.copy(files = nextFiles))
        assertFalse(report.passed)
        assertTrue(report.issues.any { it.file == "ffmpeg/pipeline.json" })
    }
}
