package dev.pott.kaputt.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/**
 * Writes a test task's classpath to a file, from inside the task's own project. Another module's
 * `mutationTest` verifying its mutants with this test task reads the file: resolving this
 * project's configurations from a task of another project is refused by Gradle (#14).
 */
@DisableCachingByDefault(because = "Lists files; nothing worth caching")
abstract class TestClasspathListing : DefaultTask() {
    @get:Classpath
    abstract val classpath: ConfigurableFileCollection

    @get:OutputFile
    abstract val listing: RegularFileProperty

    @TaskAction
    fun write() {
        listing.get().asFile.apply {
            parentFile.mkdirs()
            writeText(classpath.files.joinToString("\n") { it.absolutePath })
        }
    }

    companion object {
        /** The listing task of [testTaskName], in the test task's project. */
        fun nameFor(testTaskName: String): String = "${testTaskName}MutationClasspath"
    }
}
