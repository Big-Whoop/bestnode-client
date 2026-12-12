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

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("io.projectreactor:reactor-test")
    testImplementation(libs.archunit.junit5)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
