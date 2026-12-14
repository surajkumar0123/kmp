import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(libs.coroutines.swing)
    implementation(libs.serialization.json)
}

compose.desktop {
    application {
        mainClass = "com.render.desktop.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi)
            packageName = "Render"
            packageVersion = "1.0.0"
            modules("java.desktop", "jdk.unsupported")
            windows {
                iconFile.set(project.file("icons/icon.ico"))
            }
            // Put ffmpeg.exe and ffprobe.exe in resources/windows to ship them with the app.
            appResourcesRootDir.set(layout.projectDirectory.dir("resources"))
        }
    }
}
