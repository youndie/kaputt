package dev.pott.kaputt.gradle

/**
 * Lines added or changed since a git ref, per file, read from `git diff -U0`.
 * Mutating only these lines keeps a run to the code just written, the way
 * `cargo mutants --in-diff` does; whole files would also mutate every line
 * the change never touched.
 */
class ChangedLines(
    private val ranges: Map<String, List<IntRange>>,
    private val wholeFiles: Set<String> = emptySet(),
) {
    val files: Set<String> get() = ranges.keys + wholeFiles

    /** True when [path] (relative, `/`-separated) changed anywhere in `startLine..endLine`. */
    fun touches(
        path: String,
        startLine: Int,
        endLine: Int = startLine,
    ): Boolean {
        if (path in wholeFiles) return true
        val changed = ranges[path] ?: return false
        val span = startLine..maxOf(startLine, endLine)
        return changed.any { range -> range.first <= span.last && span.first <= range.last }
    }

    companion object {
        private val HUNK = Regex("""^@@ -\d+(?:,\d+)? \+(\d+)(?:,(\d+))? @@""")

        /**
         * Parses unified diff output with zero context. A hunk that only
         * removes lines adds nothing to mutate, so it is dropped.
         * [untracked] files count as changed throughout.
         */
        fun parse(
            diff: String,
            untracked: Collection<String> = emptyList(),
        ): ChangedLines {
            val ranges = LinkedHashMap<String, MutableList<IntRange>>()
            var current: String? = null
            diff.lineSequence().forEach { line ->
                when {
                    line.startsWith("+++ ") -> {
                        current = newPath(line.removePrefix("+++ "))
                    }

                    line.startsWith("@@ ") -> {
                        val path = current ?: return@forEach
                        val match = HUNK.find(line) ?: return@forEach
                        val start = match.groupValues[1].toInt()
                        val count = match.groupValues[2].ifEmpty { "1" }.toInt()
                        if (count > 0) {
                            ranges.getOrPut(path, ::mutableListOf) += start until start + count
                        }
                    }
                }
            }
            return ChangedLines(ranges, untracked.toSet())
        }

        private fun newPath(raw: String): String? {
            val path = unquote(raw.trimEnd())
            if (path == "/dev/null") return null
            return path.removePrefix("b/")
        }

        /** Git quotes paths with unusual characters as C strings. */
        private fun unquote(path: String): String {
            if (!path.startsWith('"') || !path.endsWith('"')) return path
            val body = path.substring(1, path.length - 1)
            val bytes = java.io.ByteArrayOutputStream()
            var i = 0
            while (i < body.length) {
                val c = body[i]
                if (c != '\\' || i + 1 >= body.length) {
                    bytes.write(c.toString().toByteArray(Charsets.UTF_8))
                    i++
                    continue
                }
                val next = body[i + 1]
                if (next in '0'..'7') {
                    bytes.write(body.substring(i + 1, i + 4).toInt(8))
                    i += 4
                } else {
                    bytes.write(
                        when (next) {
                            'n' -> '\n'.code
                            't' -> '\t'.code
                            else -> next.code
                        },
                    )
                    i += 2
                }
            }
            return bytes.toString(Charsets.UTF_8)
        }
    }
}
