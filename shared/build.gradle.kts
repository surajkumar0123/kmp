plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    android {
        namespace = "com.render.shared"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()
    }
    // Desktop target, which also gives fast JVM tests.
    jvm()
    // iOS can only be built on a Mac; other computers skip these.
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Render"
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            // api: the app modules build on these too.
            api(libs.compose.runtime)
            api(libs.compose.foundation)
            implementation(libs.compose.animation)
            api(libs.compose.material3)
            api(libs.coroutines.core)
            implementation(libs.serialization.json)
            // The last published version of the icon set; it works with newer Compose.
            implementation(libs.compose.icons)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}
