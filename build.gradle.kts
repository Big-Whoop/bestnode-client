import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    java
    alias(libs.plugins.spring.boot)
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
    // The protocol module, published by bestnode-server. GitHub Packages needs a token even to read:
    // GITHUB_ACTOR/GITHUB_TOKEN in CI, gpr.user/gpr.key in ~/.gradle/gradle.properties locally. With
    // -Pbestnode.local-protocol it comes from mavenLocal instead (publishToMavenLocal in bestnode-server).
    exclusiveContent {
        forRepository {
            if (providers.gradleProperty("bestnode.local-protocol").isPresent) {
                mavenLocal()
            } else {
                maven("https://maven.pkg.github.com/Big-Whoop/bestnode-server") {
                    name = "BestNodeProtocol"
                    credentials {
                        username = providers.gradleProperty("gpr.user").orElse(providers.environmentVariable("GITHUB_ACTOR")).orNull
                        password = providers.gradleProperty("gpr.key").orElse(providers.environmentVariable("GITHUB_TOKEN")).orNull
                    }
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

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("io.projectreactor:reactor-test")
    testImplementation(libs.archunit.junit5)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
