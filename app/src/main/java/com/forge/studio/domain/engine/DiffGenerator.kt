package com.forge.studio.domain.engine

object DiffGenerator {

    fun unifiedDiff(
        filePath: String,
        oldContent: String?,
        newContent: String,
        contextLines: Int = 2
    ): String {
        val oldLines = oldContent?.lines().orEmpty()
        val newLines = newContent.lines()

        if (oldContent == null) {
            val preview = newLines.take(40).joinToString("\n") { "+$it" }
            val extra = if (newLines.size > 40) "\n... (+${newLines.size - 40} more lines)" else ""
            return "--- /dev/null\n+++ b/$filePath\n@@ -0,0 +1,${newLines.size} @@\n$preview$extra"
        }

        if (oldLines == newLines) {
            return "No line changes in $filePath"
        }

        // Guard LCS table size on very large files
        if (oldLines.size * newLines.size > 120_000) {
            return "--- a/$filePath\n+++ b/$filePath\n@@ -1,${oldLines.size} +1,${newLines.size} @@\n" +
                "- (${oldLines.size} lines replaced)\n+ (${newLines.size} lines written)"
        }

        val m = oldLines.size
        val n = newLines.size
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (oldLines[i] == newLines[j]) {
                    1 + dp[i + 1][j + 1]
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        val ops = mutableListOf<Pair<Char, String>>()
        var i = 0
        var j = 0
        while (i < m && j < n) {
            when {
                oldLines[i] == newLines[j] -> {
                    ops += ' ' to oldLines[i]
                    i++
                    j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    ops += '-' to oldLines[i]
                    i++
                }
                else -> {
                    ops += '+' to newLines[j]
                    j++
                }
            }
        }
        while (i < m) {
            ops += '-' to oldLines[i++]
        }
        while (j < n) {
            ops += '+' to newLines[j++]
        }

        val changedIndices = ops.indices.filter { ops[it].first != ' ' }
        if (changedIndices.isEmpty()) return "No changes in $filePath"

        val include = BooleanArray(ops.size)
        for (idx in changedIndices) {
            val start = (idx - contextLines).coerceAtLeast(0)
            val end = (idx + contextLines).coerceAtMost(ops.size - 1)
            for (k in start..end) include[k] = true
        }

        val sb = StringBuilder()
        sb.appendLine("--- a/$filePath")
        sb.appendLine("+++ b/$filePath")
        sb.appendLine("@@ -1,${oldLines.size} +1,${newLines.size} @@")

        var prevIncluded = false
        var lineCount = 0
        for (idx in ops.indices) {
            if (!include[idx]) {
                if (prevIncluded) {
                    sb.appendLine("...")
                    prevIncluded = false
                }
                continue
            }
            prevIncluded = true
            if (lineCount >= 60) {
                sb.appendLine("... (diff truncated)")
                break
            }
            val (op, text) = ops[idx]
            sb.append(op).append(text).append('\n')
            lineCount++
        }
        return sb.toString().trimEnd()
    }
}
