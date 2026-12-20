package dev.pott.kaputt.gradle

/** Test classes named with `-Pmutation.tests` or the extension's `tests`. */
object TestSelection {
    /**
     * A bare class name also matches in any package, as Gradle's `--tests`
     * does; a qualified name or a wildcard pattern is taken as written.
     */
    fun classPatterns(name: String): List<String> = if ('.' in name || name.startsWith('*')) listOf(name) else listOf(name, "*.$name")
}
