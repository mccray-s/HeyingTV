import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val subtitleLocalProperties by lazy {
    Properties().apply {
        val file = rootProject.file("local.properties")
        if (file.isFile) file.inputStream().use { load(it) }
    }
}

fun subtitleCredentialLiteral(property: String, variable: String): String {
    val value = (providers.gradleProperty(property).orNull
        ?: providers.environmentVariable(variable).orNull
        ?: subtitleLocalProperties.getProperty(property, "")).trim()
    require(value.all { it in '!'..'~' }) { "$property 包含无效字符" }
    return "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""
}

android {
    namespace = "com.mccray.heyingtv"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.mccray.heyingtv"
        minSdk = 24
        targetSdk = 36
        versionCode = 3
        versionName = "1.1.0"

        buildConfigField("String", "ASSRT_SUBTITLE_TOKEN", "\"\"")
        buildConfigField("String", "OPEN_SUBTITLES_API_KEY", "\"\"")

        ndk {
            // 实机默认 32 位，ARM64 模拟器可用 -PheyingAbi=arm64-v8a 构建。
            abiFilters += providers.gradleProperty("heyingAbi").getOrElse("armeabi-v7a")
        }
    }

    buildTypes {
        // 仅自用调试 APK 带构建机的凭据；用于公开分发的 release APK 不带凭据。
        debug {
            buildConfigField("String", "ASSRT_SUBTITLE_TOKEN",
                subtitleCredentialLiteral("heying.subtitles.assrtToken", "HEYING_SUBTITLES_ASSRT_TOKEN"))
            buildConfigField("String", "OPEN_SUBTITLES_API_KEY",
                subtitleCredentialLiteral("heying.subtitles.openSubtitlesApiKey", "HEYING_SUBTITLES_OPENSUBTITLES_API_KEY"))
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.tv:tv-material:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("com.google.zxing:core:3.5.4")

    val media3 = "1.8.0"
    implementation("androidx.media3:media3-database:$media3")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    implementation("androidx.media3:media3-ui:$media3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
