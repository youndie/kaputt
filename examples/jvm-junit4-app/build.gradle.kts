plugins {
    kotlin("jvm") version "2.5.0"
    id("dev.pott.kaputt")
}

dependencies {
    testImplementation(kotlin("test-junit"))
}

kotlin {
    jvmToolchain(21)
}

// Reaches `mutationTest` the way a repository's `check` might: as a dependency, never by name.
tasks.register("mutationReachedAsDependency") {
    dependsOn("mutationTest")
}

mutation {
    // The report is easier to read without literal mutations in a sample this
    // small; drop this line to see every operator.
    operators.addAll("conditional-boundary", "negate-conditional", "math", "empty-return")
}
