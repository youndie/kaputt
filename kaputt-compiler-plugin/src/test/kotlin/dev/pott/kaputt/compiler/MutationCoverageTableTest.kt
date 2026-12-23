package dev.pott.kaputt.compiler

import dev.pott.kaputt.compiler.MutationCompilerHarness.invokeStatic
import dev.pott.kaputt.compiler.MutationCompilerHarness.withMutant
import dev.pott.kaputt.runtime.MUTATION_COVERAGE_PROPERTY
import org.jetbrains.org.objectweb.asm.ClassReader
import org.jetbrains.org.objectweb.asm.ClassVisitor
import org.jetbrains.org.objectweb.asm.MethodVisitor
import org.jetbrains.org.objectweb.asm.Opcodes
import java.io.File
import java.net.URLClassLoader
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A JVM compilation hands every guard its slot in the file's coverage table. A guard that called a
 * recorder, even one that did nothing, left kesh's expiry cycle, which has a time budget of its
 * own, a third of its work in a coverage baseline; a guard that stores and calls nothing left it
 * all of it (#17).
 */
class MutationCoverageTableTest {
    @Test
    fun `GIVEN a JVM compilation WHEN instrumenting THEN every guard is handed its slot in the file's table (#17)`() {
        val guards = guardCalls(fixture.outputDir.resolve("fixture/CountingKt.class"))

        assertEquals(fixture.mutations.size, guards.size)
        assertEquals(setOf(TABLE_GUARD), guards.toSet())
    }

    @Test
    fun `GIVEN the guard a JVM compilation calls WHEN reading its body THEN it records a hit without a call the JIT has to inline (#17)`() {
        val runtime =
            URLClassLoader(arrayOf(runtimeJar().toURI().toURL()), null).use { loader ->
                loader.getResourceAsStream("dev/pott/kaputt/runtime/MutationControlKt.class")!!.readBytes()
            }
        val calls = mutableListOf<String>()
        ClassReader(runtime).accept(
            object : ClassVisitor(Opcodes.ASM9) {
                override fun visitMethod(
                    access: Int,
                    name: String,
                    descriptor: String,
                    signature: String?,
                    exceptions: Array<out String>?,
                ): MethodVisitor? {
                    if (name != GUARD_NAME || descriptor != TABLE_GUARD) return null
                    return object : MethodVisitor(Opcodes.ASM9) {
                        override fun visitMethodInsn(
                            opcode: Int,
                            owner: String,
                            name: String,
                            descriptor: String,
                            isInterface: Boolean,
                        ) {
                            calls += "$owner.$name"
                        }
                    }
                }
            },
            0,
        )
        val length = codeLength(runtime, GUARD_NAME, TABLE_GUARD)

        // `id == active` is Intrinsics.areEqual, which the guard made without coverage calls too. The
        // other call is the branch a Gradle daemon takes (#13); the runner's process never takes it.
        assertEquals(
            listOf("dev/pott/kaputt/runtime/MutationControl_jvmKt.remoteMutationActive", "kotlin/jvm/internal/Intrinsics.areEqual"),
            calls,
        )
        assertTrue(length in 1..MAX_INLINE_SIZE, "the guard is $length bytes, more than the JIT always inlines")
    }

    @Test
    fun `GIVEN a coverage run WHEN code runs THEN the points it reached are written and the others are not`() {
        val reached =
            reachedIn(fixture) { loader ->
                assertEquals(3, invokeStatic(loader, CLASS, "countAbove", listOf(1, 5, 7, 9), 4))
            }

        val onLine = { line: Int ->
            fixture.mutations
                .filter { it.line == line }
                .map { it.id }
                .toSet()
        }
        val counted = onLine(SOURCE.lineOf("// counted"))
        val unused = onLine(SOURCE.lineOf("// never called"))
        assertTrue(counted.isNotEmpty() && unused.isNotEmpty())
        assertTrue(reached.containsAll(counted), "reached $reached, missing ${counted - reached}")
        assertTrue(reached.intersect(unused).isEmpty(), "never called, yet reached: ${reached.intersect(unused)}")
    }

    @Test
    fun `GIVEN Crypto kt and Crypto jvm kt in one package WHEN their code runs THEN each file records its own points`() {
        assertFilesRecordTheirOwnPoints("commonMain/Crypto.kt", "jvmMain/Crypto.jvm.kt")
    }

    @Test
    fun `GIVEN two files of one name in one package WHEN their code runs THEN each file records its own points`() {
        assertFilesRecordTheirOwnPoints("commonMain/Crypto.kt", "jvmMain/Crypto.kt")
    }

    /**
     * Compiles a file with many mutation points and one with few, in one package, and runs one of
     * them at a time. When both got a table of one name, the last one written served both files: the
     * many ran past its end and the few were credited with the other file's points. Classes rather
     * than top-level functions: two files of one name may not both have a file facade.
     */
    private fun assertFilesRecordTheirOwnPoints(
        large: String,
        small: String,
    ) {
        val compiled =
            MutationCompilerHarness.compile(
                mapOf(
                    large to "package fixture\n\nclass Large { fun run(a: Int): Int = (a * 2 + 1) * 3 - 4 }\n",
                    small to "package fixture\n\nclass Small { fun run(a: Int): Boolean = a > 0 }\n",
                ),
            )
        val idsOf = { path: String ->
            compiled.mutations
                .filter { it.filePath.endsWith("/$path") }
                .map { it.id }
                .toSet()
        }
        assertTrue(idsOf(small).isNotEmpty() && idsOf(small).size < idsOf(large).size)

        val reachedBy = { name: String ->
            reachedIn(compiled) { loader ->
                val type = loader.loadClass("fixture.$name")
                type.getMethod("run", Int::class.java).invoke(type.getConstructor().newInstance(), 1)
            }
        }
        assertEquals(idsOf(large), reachedBy("Large"))
        assertEquals(idsOf(small), reachedBy("Small"))
    }

    /** The ids of the points [block] reaches in a coverage run of [compiled]. */
    private fun reachedIn(
        compiled: MutationCompilerHarness.CompiledFixture,
        block: (ClassLoader) -> Any?,
    ): Set<String> {
        val dir = createTempDirectory("kaputt-coverage").toFile()
        try {
            val file = dir.resolve("coverage.tsv")
            System.setProperty(MUTATION_COVERAGE_PROPERTY, file.path)
            try {
                withMutant(compiled, null) { loader ->
                    block(loader)
                    invokeStatic(loader, "dev.pott.kaputt.runtime.MutationControlKt", "flushMutationCoverage")
                }
            } finally {
                System.clearProperty(MUTATION_COVERAGE_PROPERTY)
            }
            return file.readLines().map { it.substringBefore('\t') }.toSet()
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun guardCalls(classFile: File): List<String> {
        val guards = mutableListOf<String>()
        ClassReader(classFile.readBytes()).accept(
            object : ClassVisitor(Opcodes.ASM9) {
                override fun visitMethod(
                    access: Int,
                    name: String,
                    descriptor: String,
                    signature: String?,
                    exceptions: Array<out String>?,
                ): MethodVisitor =
                    object : MethodVisitor(Opcodes.ASM9) {
                        override fun visitMethodInsn(
                            opcode: Int,
                            owner: String,
                            name: String,
                            descriptor: String,
                            isInterface: Boolean,
                        ) {
                            if (owner == RUNTIME_CLASS && name == GUARD_NAME) guards += descriptor
                        }
                    }
            },
            0,
        )
        return guards
    }

    /** The `code_length` of [name][descriptor] in [classFile]: the JIT's inlining limits count these bytes. */
    private fun codeLength(
        classFile: ByteArray,
        name: String,
        descriptor: String,
    ): Int {
        val input = java.io.DataInputStream(classFile.inputStream())
        input.skipBytes(8)
        val utf8 = HashMap<Int, String>()
        var index = 1
        val count = input.readUnsignedShort()
        while (index < count) {
            when (val tag = input.readUnsignedByte()) {
                1 -> utf8[index] = input.readUTF()
                3, 4 -> input.skipBytes(4)
                5, 6 -> input.skipBytes(8).also { index++ }
                7, 8, 16, 19, 20 -> input.skipBytes(2)
                9, 10, 11, 12, 17, 18 -> input.skipBytes(4)
                15 -> input.skipBytes(3)
                else -> error("constant pool tag $tag")
            }
            index++
        }
        input.skipBytes(6)
        input.skipBytes(2 * input.readUnsignedShort())

        fun members(onMember: (String, String, () -> Int?) -> Int?): Int? {
            repeat(input.readUnsignedShort()) {
                input.skipBytes(2)
                val memberName = utf8.getValue(input.readUnsignedShort())
                val memberDescriptor = utf8.getValue(input.readUnsignedShort())
                var code: Int? = null
                repeat(input.readUnsignedShort()) {
                    val attribute = utf8.getValue(input.readUnsignedShort())
                    val length = input.readInt()
                    if (attribute == "Code") {
                        input.skipBytes(4)
                        code = input.readInt()
                        input.skipBytes(length - 8)
                    } else {
                        input.skipBytes(length)
                    }
                }
                onMember(memberName, memberDescriptor) { code }?.let { return it }
            }
            return null
        }
        members { _, _, _ -> null }
        return requireNotNull(members { n, d, code -> if (n == name && d == descriptor) code() else null }) { "$name$descriptor not found" }
    }

    private fun runtimeJar(): File =
        System
            .getProperty("mutation.test.fixtureClasspath")
            .split(File.pathSeparator)
            .map(::File)
            .first { it.name.startsWith("kaputt-runtime") || it.path.contains("kaputt-runtime") }

    private companion object {
        const val CLASS = "fixture.CountingKt"
        const val RUNTIME_CLASS = "dev/pott/kaputt/runtime/MutationControlKt"
        const val GUARD_NAME = "isMutationActive"
        const val TABLE_GUARD = "(Ljava/lang/String;[ZI)Z"

        /** HotSpot's `MaxInlineSize`: a callee this small is inlined at every call site, hot or not. */
        const val MAX_INLINE_SIZE = 35

        val SOURCE =
            """
            @file:JvmName("CountingKt")

            package fixture

            fun countAbove(values: List<Int>, floor: Int): Int {
                var count = 0
                for (value in values) if (value > floor) count += 1 // counted
                return count
            }

            fun unused(a: Int): Int = a * 2 + 1 // never called
            """.trimIndent()

        val fixture = MutationCompilerHarness.compile(SOURCE)

        fun String.lineOf(marker: String): Int = lines().indexOfFirst { marker in it } + 1
    }
}
