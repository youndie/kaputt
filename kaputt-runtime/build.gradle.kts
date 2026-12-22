plugins {
    id("org.jetbrains.kotlin.multiplatform")
    `maven-publish`
}

kotlin {
    jvmToolchain(21)

    // The runtime is loaded into the consumer's test JVM, so it targets the
    // oldest bytecode a Kotlin project is likely to run on rather than the
    // toolchain used to build it.
    jvm {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
            // Only generated code calls into the runtime. A parameter check costs bytes in every
            // guard, and the guard has to stay small enough to be inlined everywhere (#17).
            freeCompilerArgs.add("-Xno-param-assertions")
        }
    }
    // Say the same in the published metadata: without the attribute a consumer on an older JVM
    // resolves the jar and fails at class loading instead of at resolution.
    configurations
        .matching { it.name == "jvmApiElements" || it.name == "jvmRuntimeElements" }
        .configureEach {
            attributes.attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 11)
        }
    iosArm64()
    iosSimulatorArm64()
    macosArm64()
    linuxX64()
    linuxArm64()

    applyDefaultHierarchyTemplate()

    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jvmMain.dependencies {
            // kotlin-test on the jvm target maps @kotlin.test.Test onto JUnit;
            // the runner only needs the annotation/launcher types at compile
            // time; at runtime they come from the module under test.
            compileOnly("junit:junit:4.13.2")
            compileOnly("org.junit.platform:junit-platform-launcher:1.14.4")
        }
        jvmTest.dependencies {
            implementation("junit:junit:4.13.2")
            // Both frameworks on one classpath, as in a JUnit Platform suite
            // that carries junit:junit through the vintage engine or ui-test.
            implementation("org.junit.platform:junit-platform-launcher:1.14.4")
            // Jupiter samples for PlatformDriverTest. The module's own tests run on JUnit 4, so
            // Gradle never runs the samples by itself.
            implementation("org.junit.jupiter:junit-jupiter-engine:5.14.4")
        }
    }
}
