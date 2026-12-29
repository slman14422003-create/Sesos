import com.android.build.api.variant.FilterConfiguration

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val ytdlAndroid = "0.18.1"
// R8 is on by default for release; -Pminify=false turns it off
val minify = (findProperty("minify") as String?)?.toBoolean() ?: true
val abiList: List<String> = (findProperty("abis") as String?)?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() } ?: listOf("arm64-v8a", "armeabi-v7a")
val ksFile: String? = System.getenv("KEYSTORE_FILE")
// Secrets pasted into GitHub often carry a trailing newline or invisible characters -> keep printable ASCII only
fun cleanSecret(name: String): String? =
    System.getenv(name)?.filter { it.code in 33..126 }?.takeIf { it.isNotEmpty() }

configurations.configureEach {
    resolutionStrategy.eachDependency {
        // Newer releases require AGP 9.1+; keep the versions AGP 8.7.x accepts.
        if (requested.group == "androidx.lifecycle") useVersion("2.8.7")
        if (requested.group == "androidx.core" && (requested.name == "core" || requested.name == "core-ktx")) useVersion("1.15.0")
    }
}

android {
    namespace = "com.sesos.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.sesos.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
        resValue("string", "ytdl_library_version", ytdlAndroid)
        // AGP 8.7 form of the locale filter (androidResources.localeFilters needs 8.8)
        resourceConfigurations += listOf("ar", "en")
    }

    signingConfigs {
        if (ksFile != null) {
            create("release") {
                storeFile = file(ksFile)
                storePassword = cleanSecret("KEYSTORE_PASSWORD")
                keyAlias = cleanSecret("KEY_ALIAS")
                keyPassword = cleanSecret("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = minify
            isShrinkResources = minify
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (ksFile != null) signingConfigs.getByName("release")
            else signingConfigs.getByName("debug")
        }
    }

    // yt-dlp + python + ffmpeg are shipped as native libs and must be extracted to disk.
    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += "**/libc++_shared.so"
        }
        resources {
            excludes += listOf(
                "META-INF/*.version", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/DEPENDENCIES",
                "META-INF/AL2.0", "META-INF/LGPL2.1", "DebugProbesKt.bin", "kotlin-tooling-metadata.json"
            )
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include(*abiList.toTypedArray())
            isUniversalApk = false
        }
    }

    testOptions { unitTests.isReturnDefaultValues = true }

    buildFeatures { compose = true }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        // GeckoView may be built with a newer Kotlin than 2.0.21
        freeCompilerArgs += "-Xskip-metadata-version-check"
    }
}

// each ABI APK gets its own versionCode (armeabi-v7a 11, arm64-v8a 12) so builds of different ABIs never clash
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            val abi = output.filters.find { it.filterType == FilterConfiguration.FilterType.ABI }?.identifier
            val rank = when (abi) { "armeabi-v7a" -> 1; "arm64-v8a" -> 2; "x86" -> 3; "x86_64" -> 4; else -> 0 }
            // grows with every CI run, so a newer release always installs over an older one
            val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
            output.versionCode.set(build * 10 + rank)
        }
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.4")
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.26.5")

    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")

    // in-app video preview (progressive mp4 / HLS) before downloading
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    // Sign-in opens the system browser (Custom Tabs), see LoginLauncher
    implementation("androidx.browser:browser:1.8.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // yt-dlp engine (bundled Python + yt-dlp) and ffmpeg for merging / mp3 conversion
    implementation("io.github.junkfood02.youtubedl-android:library:$ytdlAndroid")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:$ytdlAndroid")

    // persistent download state: Room keeps the items, DataStore keeps small flags
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
