import org.icpclive.gradle.tasks.GitVersionFilesTask
import org.icpclive.gradle.tasks.PackExamplesTask

plugins {
    id("live.kotlin-conventions")
    id("live.library-conventions")
}

dependencies {
    api(libs.cli)
    implementation("io.ktor:ktor-server-content-negotiation:3.6.1")
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.server.autoHeadResponse)
    implementation(libs.ktor.server.callLogging)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cors)
    implementation(libs.ktor.server.defaultHeaders)
    implementation(libs.ktor.server.html)
    implementation(libs.ktor.server.netty) {
        // temprary workaround, remove on ktor update, when it would be a separate module with http3.
        exclude(group = "io.netty", module = "netty-codec-http3")
    }
    implementation(libs.ktor.server.statusPages)
    implementation(libs.ktor.server.compression)
    implementation(libs.ktor.server.websockets)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.server.auth)
    implementation(projects.cds.core)
    implementation(projects.cds.utils)
    api(libs.logback)
}

tasks {

    val gitVersionFiles = register<GitVersionFilesTask>("gitVersionFiles") {
        outputDirectory.set(project.layout.buildDirectory.dir("git_version_files"))
    }

    val advancedExamples = register<PackExamplesTask>("advancedExamples") {
        sourceDirectory.set(rootProject.isolated.projectDirectory.dir( "config/_examples/_advanced"))
        packedDirectory.set(project.layout.buildDirectory.dir("advanced_examples"))
    }
    val visualConfigExamples = register<PackExamplesTask>("visualConfigExamples") {
        sourceDirectory.set(rootProject.isolated.projectDirectory.dir("config/_examples/_visual-config"))
        packedDirectory.set(project.layout.buildDirectory.dir("visual_examples"))
    }
    val settingsExamples = register<PackExamplesTask>("settingsExamples") {
        sourceDirectory.set(rootProject.isolated.projectDirectory.dir("config/_examples/_settings"))
        packedDirectory.set(project.layout.buildDirectory.dir("settings_examples"))
    }


    processResources {
        from(gitVersionFiles) {
            into("org/icpclive/git")
        }
        from(advancedExamples) {
            into("examples/advanced")
        }
        from(visualConfigExamples) {
            into("examples/visual")
        }
        from(settingsExamples) {
            into("examples/settings")
        }
    }
}