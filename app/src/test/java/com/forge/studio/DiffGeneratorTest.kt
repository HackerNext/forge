package com.forge.studio

import com.forge.studio.domain.engine.DiffGenerator
import org.junit.Assert.assertTrue
import org.junit.Test

class DiffGeneratorTest {

    @Test
    fun `unified diff highlights added and removed lines`() {
        val oldText = """
            line1
            const color = '#000000';
            line3
        """.trimIndent()
        val newText = """
            line1
            const color = '#FF6B35';
            const glow = true;
            line3
        """.trimIndent()

        val diff = DiffGenerator.unifiedDiff("src/Composition.tsx", oldText, newText)
        assertTrue(diff.contains("--- a/src/Composition.tsx"))
        assertTrue(diff.contains("+++ b/src/Composition.tsx"))
        assertTrue(diff.contains("-const color = '#000000';"))
        assertTrue(diff.contains("+const color = '#FF6B35';"))
        assertTrue(diff.contains("+const glow = true;"))
    }

    @Test
    fun `new file diff uses dev null header`() {
        val diff = DiffGenerator.unifiedDiff("src/NewScene.tsx", null, "export const A = 1;")
        assertTrue(diff.contains("--- /dev/null"))
        assertTrue(diff.contains("+export const A = 1;"))
    }
}
