import org.springframework.boot.gradle.plugin.SpringBootPlugin

import com.github.gradle.node.npm.task.NpmTask

plugins {
    java
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.node.gradle)
}

group = "ch.fahsel.bestnode"
version = "0.1.0-SNAPSHOT"
description = "Runs a UCI chess engine on the user's machine and connects it to a BestNode server"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
    // chesslib is published on JitPack only (ADR 0007 of the server); nothing else may come from there
    exclusiveContent {
        forRepository {
            maven("https://jitpack.io")
        }
        filter {
            includeGroup("com.github.bhlangonijr")
        }
    }
    // The protocol module, published by bestnode-server to Peter's Nexus until Maven Central (server ADR 0020):
    // readable without a login, but only in his LAN, over plain HTTP. Outside it, -Pbestnode.local-protocol
    // takes it from mavenLocal instead (publishToMavenLocal in bestnode-server).
    exclusiveContent {
        forRepository {
            if (providers.gradleProperty("bestnode.local-protocol").isPresent) {
                mavenLocal()
            } else {
                maven("http://truenas.lan.fahsel.ch:8081/repository/maven-public/") {
                    name = "BestNodeNexus"
                    isAllowInsecureProtocol = true
                }
            }
        }
        filter {
            includeGroup("ch.fahsel.bestnode")
        }
    }
}

dependencies {
    implementation(platform(SpringBootPlugin.BOM_COORDINATES))
    implementation("org.springframework.boot:spring-boot-starter-webflux")
    implementation(libs.chesslib)
    implementation(libs.bestnode.protocol)
    // the settings file the web UI writes (F10)
    implementation("tools.jackson.dataformat:jackson-dataformat-yaml")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("io.projectreactor:reactor-test")
    testImplementation(libs.archunit.junit5)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}

// The web UI (F10, ADR 1003): built with the Node version below, tested with Vitest in `check`, and served
// from the jar's static resources, as in the server (its ADR 0009).
val frontend = layout.projectDirectory.dir("src/main/frontend")
val frontendSources = listOf("src", "public", "index.html", "package.json", "package-lock.json", "tsconfig.json", "vite.config.ts")
    .map { frontend.file(it) }

node {
    version = "24.24.0"
    download = true
    npmInstallCommand = "ci"
    nodeProjectDir = frontend.asFile
}

val buildFrontend = tasks.register<NpmTask>("buildFrontend") {
    description = "Type-checks and bundles the web UI."
    dependsOn(tasks.npmInstall)
    val output = layout.buildDirectory.dir("frontend")
    args = listOf("run", "build")
    environment = mapOf("BESTNODE_UI_OUT" to output.get().asFile.absolutePath)
    inputs.files(frontendSources)
    outputs.dir(output)
}

val testFrontend = tasks.register<NpmTask>("testFrontend") {
    description = "Runs the web UI's Vitest tests."
    dependsOn(tasks.npmInstall)
    args = listOf("run", "test")
    inputs.files(frontendSources)
    inputs.dir(layout.projectDirectory.dir("branding")) // palette.test.ts checks the logo files
    val marker = layout.buildDirectory.file("frontend-tests/passed")
    outputs.file(marker)
    doLast { marker.get().asFile.writeText("passed\n") }
}

tasks.processResources {
    from(buildFrontend) {
        into("static")
    }
}

tasks.check {
    dependsOn(testFrontend)
}
