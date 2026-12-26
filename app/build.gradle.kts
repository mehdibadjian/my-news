import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val appVersionCode = project.findProperty("versionCode")?.toString()?.toIntOrNull() ?: 1
val appVersionName = project.findProperty("versionName")?.toString() ?: "1.0.0"

val keystoreProps = Properties().apply {
    val propsFile = rootProject.file("keystore.properties")
    if (propsFile.exists()) {
        propsFile.inputStream().use { load(it) }
    }
}

fun signingProp(envKey: String, vararg fileKeys: String): String? {
    val envVal = System.getenv(envKey)?.takeIf { it.isNotBlank() }
    if (envVal != null) return envVal
    for (key in fileKeys) {
        val v = keystoreProps.getProperty(key)?.takeIf { it.isNotBlank() }
        if (v != null) return v
    }
    return null
}

val releaseKeystorePath = signingProp("SIGNING_KEYSTORE_PATH", "SIGNING_KEYSTORE_PATH", "storeFile")
val releaseStorePassword = signingProp("SIGNING_STORE_PASSWORD", "SIGNING_STORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingProp("SIGNING_KEY_ALIAS", "SIGNING_KEY_ALIAS", "keyAlias")
val releaseKeyPassword = signingProp("SIGNING_KEY_PASSWORD", "SIGNING_KEY_PASSWORD", "keyPassword")

android {
    namespace = "dev.signalengine.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.signalengine.app"
        minSdk = 31
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
    }

    signingConfigs {
        if (!releaseKeystorePath.isNullOrBlank()) {
            val keystoreFile = file(releaseKeystorePath).let { candidate ->
                if (candidate.exists()) candidate else rootProject.file(releaseKeystorePath)
            }
            if (keystoreFile.exists()) {
                create("release") {
                    storeFile = keystoreFile
                    storePassword = releaseStorePassword
                    keyAlias = releaseKeyAlias
                    keyPassword = releaseKeyPassword
                }
            }
        }
    }

    buildTypes {
        release {
            // Keep R8 disabled while on AGP 8.13.2 + Kotlin 2.4.0 (R8 8.13 cannot parse Kotlin 2.4 metadata).
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:database"))
    implementation(project(":core:network"))
    implementation(project(":core:ai-edge"))
    implementation(project(":feature:ingestion"))
    implementation(project(":feature:digest"))
    implementation(project(":feature:rag-chat"))
    implementation(project(":feature:sharing"))
    implementation(project(":feature:widget"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
}
