import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val generatedSourceRes = layout.buildDirectory.dir("generated/source-assets/res")
val generatedSourceDrawables = layout.buildDirectory.dir("generated/source-assets/res/drawable-nodpi")
val generatedSourceVectorDrawables = layout.buildDirectory.dir("generated/source-assets/res/drawable")
val generatedProtectedAssets = layout.buildDirectory.dir("generated/protected-puppies/assets")
val generatedProtectedSource = layout.buildDirectory.dir("generated/protected-puppies/source")
val originalMainSourceDir = layout.projectDirectory.dir("src/main/java")
val puppySvgSourceDir = layout.projectDirectory.dir("src/main/puppy-svg")
val protectedPuppySourceDir = layout.buildDirectory.dir("generated/puppy-vectors").get()
val legalSourceDir = rootProject.file("../assets/legal")
val appLogoSourceDir = rootProject.file("../assets/logos")
val publicRepoEnvFile = rootProject.file("../.env")

fun loadPublicRepoEnv(file: File): Map<String, String> {
    if (!file.isFile) return emptyMap()
    return file.readLines(Charsets.UTF_8)
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") && "=" in it }
        .associate { line ->
            val split = line.indexOf('=')
            line.substring(0, split).trim() to line.substring(split + 1).trim()
        }
}

val publicRepoEnv = loadPublicRepoEnv(publicRepoEnvFile)

fun publicRepoSetting(name: String): String =
    System.getenv(name)?.trim()?.takeIf { it.isNotEmpty() }
        ?: publicRepoEnv[name].orEmpty()

fun quotedBuildConfig(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

val requiredPublicDiscordSettings = listOf(
    "DISCORD_CLIENT_ID",
    "DISCORD_GUILD_ID",
    "DISCORD_ROLE_DEVELOPER_ID",
    "DISCORD_ROLE_ADMIN_ID",
    "DISCORD_ROLE_PUP_MEMBERS_ID",
    "DISCORD_ROLE_GUEST_ID"
)
requiredPublicDiscordSettings.forEach { key ->
    require(publicRepoSetting(key).isNotBlank()) {
        "Missing public Discord configuration: $key"
    }
}

val requiredPublicSupabaseSettings = listOf(
    "SUPABASE_URL",
    "SUPABASE_PUBLISHABLE_KEY"
)
requiredPublicSupabaseSettings.forEach { key ->
    require(publicRepoSetting(key).isNotBlank()) {
        "Missing public Supabase configuration: $key"
    }
}

val v1ProtectedPuppyIds = listOf(
    "classic",
    "golden",
    "poodle",
    "spotty",
    "midnight",
    "cloud",
    "aurora",
    "cocoa",
    "snowball",
    "galaxy",
    "neon_buddy",
    "golden_night",
    "halloween",
    "santa",
    "birthday",
    "dev_pup",
    "secret_snoot",
    "classic_forever"
)

val v2ProtectedPuppyIds = listOf(
    "v2_frost",
    "v2_honey",
    "v2_biscuit",
    "v2_onyx",
    "v2_domino",
    "v2_chestnut",
    "v2_prism",
    "v2_flurry"
)

val PUPPY_KEY_MASK_A = "f382c0752e0bda1c7ac539661e2a2eb12a01202e848a1f2fd925bceddd3e9ca8"
val PUPPY_KEY_MASK_B = "aad54e1243c251683af5c3709dfb34ff888e9f8de7b81104716bb120c239984f"

fun puppyHexToBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { index ->
    hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
}

fun puppyAssetKey(): ByteArray {
    val a = puppyHexToBytes(PUPPY_KEY_MASK_A)
    val b = puppyHexToBytes(PUPPY_KEY_MASK_B)
    return ByteArray(a.size) { index -> (a[index].toInt() xor b[index].toInt()).toByte() }
}

fun protectPuppyAsset(assetId: String, plain: ByteArray): ByteArray {
    val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(puppyAssetKey(), "AES"), GCMParameterSpec(128, nonce))
    cipher.updateAAD("puppy-clicker:$assetId".toByteArray(Charsets.UTF_8))
    val encrypted = cipher.doFinal(plain)
    return "PCP1".toByteArray(Charsets.US_ASCII) + nonce + encrypted
}

val playUploadStoreFilePath =
    System.getenv("PUPPY_UPLOAD_STORE_FILE")
        ?: System.getenv("PUPPY_SIGNING_STORE_FILE")
val playUploadStorePassword =
    System.getenv("PUPPY_UPLOAD_STORE_PASSWORD")
        ?: System.getenv("PUPPY_SIGNING_STORE_PASSWORD")
val playUploadKeyAlias =
    System.getenv("PUPPY_UPLOAD_KEY_ALIAS")
        ?: System.getenv("PUPPY_SIGNING_KEY_ALIAS")
val playUploadKeyPassword =
    System.getenv("PUPPY_UPLOAD_KEY_PASSWORD")
        ?: System.getenv("PUPPY_SIGNING_KEY_PASSWORD")
val hasPlayUploadSigning = listOf(
    playUploadStoreFilePath,
    playUploadStorePassword,
    playUploadKeyAlias,
    playUploadKeyPassword
).all { !it.isNullOrBlank() }

val playUploadCertSha256 = "FF:BF:F1:C6:C6:CC:96:EC:8E:4C:56:73:20:27:C9:A8:C0:09:47:8B:E2:E9:14:E5:55:C9:CE:5A:07:19:34:B8"
val playDeploymentCertSha256 = "63:E3:F1:5F:39:69:5B:74:F9:3B:A8:3F:27:51:86:FC:3D:45:FB:A9:5A:9C:7E:27:E1:E5:AA:14:55:51:25:EC"
val playHybridClassicalCertSha256 = "67:41:63:6C:29:75:29:66:9C:1E:1A:1A:08:59:18:67:A8:4F:AD:76:4B:1C:9D:9E:BB:DB:19:31:5A:17:5B:C9"
val playHybridPqcCertSha256 = "99:23:02:B9:01:AE:D7:44:49:E2:46:B4:00:4B:95:1B:19:14:16:34:84:63:54:5C:24:8E:EB:3F:A9:2A:88:AD"

val puppyCompileSdk = 36
val puppyMinSdk = 26
val puppyTargetSdk = 36

android {
    namespace = "com.harleytg.puppyclicker"
    compileSdk = puppyCompileSdk

    defaultConfig {
        applicationId = "com.harleytg.puppyclicker"
        minSdk = puppyMinSdk
        targetSdk = puppyTargetSdk
        versionCode = 35
        versionName = "1.7.21"
        testInstrumentationRunner = "com.harleytg.puppyclicker.PuppyTestRunner"

        buildConfigField("int", "MIN_ANDROID_SDK", puppyMinSdk.toString())
        buildConfigField("int", "TARGET_ANDROID_SDK", puppyTargetSdk.toString())
        buildConfigField("int", "COMPILE_ANDROID_SDK", puppyCompileSdk.toString())
        buildConfigField("String", "PLAY_UPLOAD_CERT_SHA256", quotedBuildConfig(playUploadCertSha256))
        buildConfigField("String", "PLAY_DEPLOYMENT_CERT_SHA256", quotedBuildConfig(playDeploymentCertSha256))
        buildConfigField("String", "PLAY_HYBRID_CLASSICAL_CERT_SHA256", quotedBuildConfig(playHybridClassicalCertSha256))
        buildConfigField("String", "PLAY_HYBRID_PQC_CERT_SHA256", quotedBuildConfig(playHybridPqcCertSha256))

        buildConfigField("String", "DISCORD_CLIENT_ID", quotedBuildConfig(publicRepoSetting("DISCORD_CLIENT_ID")))
        buildConfigField("String", "DISCORD_GUILD_ID", quotedBuildConfig(publicRepoSetting("DISCORD_GUILD_ID")))
        buildConfigField("String", "DISCORD_ROLE_DEVELOPER_ID", quotedBuildConfig(publicRepoSetting("DISCORD_ROLE_DEVELOPER_ID")))
        buildConfigField("String", "DISCORD_ROLE_ADMIN_ID", quotedBuildConfig(publicRepoSetting("DISCORD_ROLE_ADMIN_ID")))
        buildConfigField("String", "DISCORD_ROLE_PUP_MEMBERS_ID", quotedBuildConfig(publicRepoSetting("DISCORD_ROLE_PUP_MEMBERS_ID")))
        buildConfigField("String", "DISCORD_ROLE_GUEST_ID", quotedBuildConfig(publicRepoSetting("DISCORD_ROLE_GUEST_ID")))
        buildConfigField("String", "DISCORD_UNLOCK_DEVELOPER_PUPPY_ID", quotedBuildConfig(publicRepoSetting("DISCORD_UNLOCK_DEVELOPER_PUPPY_ID")))
        buildConfigField("String", "DISCORD_UNLOCK_ADMIN_PUPPY_ID", quotedBuildConfig(publicRepoSetting("DISCORD_UNLOCK_ADMIN_PUPPY_ID")))
        buildConfigField("String", "DISCORD_UNLOCK_PUP_MEMBERS_PUPPY_ID", quotedBuildConfig(publicRepoSetting("DISCORD_UNLOCK_PUP_MEMBERS_PUPPY_ID")))
        buildConfigField("String", "DISCORD_UNLOCK_GUEST_PUPPY_ID", quotedBuildConfig(publicRepoSetting("DISCORD_UNLOCK_GUEST_PUPPY_ID")))
        buildConfigField("String", "SUPABASE_URL", quotedBuildConfig(publicRepoSetting("SUPABASE_URL")))
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", quotedBuildConfig(publicRepoSetting("SUPABASE_PUBLISHABLE_KEY")))
        buildConfigField("String", "PUPPY_AUTH_BOT_URL", quotedBuildConfig(publicRepoSetting("PUPPY_AUTH_BOT_URL")))
    }

    signingConfigs {
        getByName("debug") {
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
            enableV4Signing = true
        }

        if (hasPlayUploadSigning) {
            create("playUpload") {
                // This key authenticates the AAB upload to Google Play. It is NOT the
                // Google-held app-signing key that signs APKs delivered to users.
                storeFile = file(playUploadStoreFilePath!!)
                storePassword = playUploadStorePassword
                keyAlias = playUploadKeyAlias
                keyPassword = playUploadKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = true
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            // R8 shrinking/optimization/obfuscation is required by Google Play's
            // Product Requirements (DEX over 10 MB needs at least 25% optimization
            // coverage). The codebase uses no reflection, serialization frameworks
            // or JNI, so the default optimize rules plus library consumer rules
            // apply; proguard-rules.pro stays empty unless a build proves a need.
            isMinifyEnabled = true
            isShrinkResources = true
            // The rendered Lucky Pup Wheel PNGs compile normally in debug, but AAPT2's
            // release PNG cruncher can crash while recompressing them. Preserve the exact
            // repository artwork and package it without destructive re-crunching.
            isCrunchPngs = false
            signingConfigs.findByName("playUpload")?.let { signingConfig = it }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets["main"].res.srcDir(generatedSourceRes)
    sourceSets["main"].res.exclude("**/v1_*.xml")
    sourceSets["main"].res.exclude("**/v2_*.xml")
    sourceSets["main"].assets.srcDir(generatedProtectedAssets)
    sourceSets["main"].java.setSrcDirs(listOf(generatedProtectedSource))

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

val compilePuppySvg by tasks.registering(Exec::class) {
    description = "Compiles exact SVG paths for the existing Android puppy renderer."
    group = "puppy clicker"
    inputs.dir(puppySvgSourceDir)
    inputs.files(rootProject.file("tools/puppy_svg.py"), rootProject.file("tools/check_puppy_vectors.py"))
    outputs.dir(protectedPuppySourceDir)
    commandLine(
        "python3", rootProject.file("tools/puppy_svg.py").absolutePath,
        "--source-dir", puppySvgSourceDir.asFile.absolutePath,
        "--output-dir", protectedPuppySourceDir.asFile.absolutePath
    )
}

val prepareProtectedPuppyAssets by tasks.registering {
    dependsOn(compilePuppySvg)
    description = "Encrypts V1/V2 puppy artwork and packages repository-managed legal documents into APK assets."
    group = "puppy clicker"
    inputs.files(v1ProtectedPuppyIds.map { protectedPuppySourceDir.file("v1_$it.xml") })
    inputs.files(v2ProtectedPuppyIds.map { protectedPuppySourceDir.file("$it.xml") })
    inputs.dir(legalSourceDir)
    inputs.dir(appLogoSourceDir)
    outputs.dir(generatedProtectedAssets)
    outputs.dir(generatedSourceDrawables)
    outputs.dir(generatedSourceVectorDrawables)

    doLast {
        val assetRoot = generatedProtectedAssets.get().asFile
        val puppyAssetDir = assetRoot.resolve("puppies")
        val legalAssetDir = assetRoot.resolve("legal")
        val drawableDir = generatedSourceDrawables.get().asFile
        val vectorDrawableDir = generatedSourceVectorDrawables.get().asFile

        puppyAssetDir.deleteRecursively()
        puppyAssetDir.mkdirs()
        legalAssetDir.deleteRecursively()
        legalAssetDir.mkdirs()
        drawableDir.mkdirs()
        vectorDrawableDir.mkdirs()

        require(legalSourceDir.isDirectory) { "Missing repository legal source directory: ${legalSourceDir.path}" }
        listOf("terms-of-use.md", "privacy-policy.md").forEach { fileName ->
            val source = legalSourceDir.resolve(fileName)
            require(source.isFile) { "Missing repository legal document: ${source.path}" }
            source.copyTo(legalAssetDir.resolve(fileName), overwrite = true)
        }

        v1ProtectedPuppyIds.forEach { styleId ->
            val assetId = "v1_$styleId"
            val source = protectedPuppySourceDir.file("$assetId.xml").asFile
            require(source.isFile) { "Missing protected V1 puppy vector: ${source.path}" }
            puppyAssetDir.resolve("$assetId.pup").writeBytes(
                protectPuppyAsset(assetId, source.readBytes())
            )
        }

        v2ProtectedPuppyIds.forEach { assetId ->
            val source = protectedPuppySourceDir.file("$assetId.xml").asFile
            require(source.isFile) { "Missing protected V2 puppy vector: ${source.path}" }
            puppyAssetDir.resolve("$assetId.pup").writeBytes(
                protectPuppyAsset(assetId, source.readBytes())
            )
        }

        mapOf(
            "source_logo" to "puppy_clicker.png",
            "harleys_studios_icon" to "harleys_studios.png"
        ).forEach { (drawableBaseName, assetName) ->
            val source = appLogoSourceDir.resolve(assetName)
            require(source.isFile) { "Missing repository app logo: ${source.path}" }

            val header = source.inputStream().use { it.readNBytes(8) }
            val extension = when {
                header.size >= 8 &&
                    header[0] == 0x89.toByte() &&
                    header[1] == 0x50.toByte() &&
                    header[2] == 0x4E.toByte() &&
                    header[3] == 0x47.toByte() &&
                    header[4] == 0x0D.toByte() &&
                    header[5] == 0x0A.toByte() &&
                    header[6] == 0x1A.toByte() &&
                    header[7] == 0x0A.toByte() -> "png"
                header.size >= 3 &&
                    header[0] == 0xFF.toByte() &&
                    header[1] == 0xD8.toByte() &&
                    header[2] == 0xFF.toByte() -> "jpg"
                else -> error("Unsupported repository app logo format: ${source.path}")
            }

            drawableDir.resolve("$drawableBaseName.png").delete()
            drawableDir.resolve("$drawableBaseName.jpg").delete()
            source.copyTo(drawableDir.resolve("$drawableBaseName.$extension"), overwrite = true)
        }

        vectorDrawableDir.resolve("source_pup.xml").writeText(
            """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="256dp" android:height="256dp"
    android:viewportWidth="256" android:viewportHeight="256">
    <path android:fillColor="#00B8F0"
        android:pathData="M128,38C87,38 54,70 54,109c0,27 15,50 38,62 -10,10 -17,24 -17,39 0,7 6,12 13,12h80c7,0 13,-5 13,-12 0,-15 -7,-29 -17,-39 23,-12 38,-35 38,-62 0,-39 -33,-71 -74,-71zM92,94a16,16 0,1 1,0 32,16 16,0 0,1 0,-32zM164,94a16,16 0,1 1,0 32,16 16,0 0,1 0,-32zM104,145c14,12 34,12 48,0 4,-3 9,2 6,6 -16,19 -44,19 -60,0 -3,-4 2,-9 6,-6z"/>
</vector>
"""
        )
    }
}

val generateProtectedPuppySources by tasks.registering {
    description = "Copies app Kotlin sources and routes V6 portraits through streamed PNG artwork."
    group = "puppy clicker"
    inputs.dir(originalMainSourceDir)
    outputs.dir(generatedProtectedSource)

    doLast {
        val targetRoot = generatedProtectedSource.get().asFile
        targetRoot.deleteRecursively()
        targetRoot.mkdirs()

        project.copy {
            from(originalMainSourceDir)
            into(targetRoot)
        }

        val target = targetRoot.resolve("com/harleytg/puppyclicker/PuppyClickerV6Activity.kt")
        require(target.isFile) { "Unable to locate copied PuppyClickerV6Activity.kt" }

        val source = target.readText()
        val portraitStart = source.indexOf("@Composable\nprivate fun V6PuppyPortrait")
        val backgroundStart = source.indexOf("\nprivate fun v6PuppyBackground", portraitStart)
        require(portraitStart >= 0 && backgroundStart > portraitStart) {
            "Unable to locate V6 puppy portrait block for protection transform"
        }

        val replacement = """@Composable
private fun V6PuppyPortrait(styleId: String, size: Dp, accessory: String = "None", unlocked: Boolean = true) {
    StreamedPuppyPortrait(
        styleId = styleId,
        size = size,
        accessory = accessory,
        unlocked = unlocked,
        background = v6PuppyBackground(styleId),
        furFilter = null
    )
}
"""

        target.writeText(source.substring(0, portraitStart) + replacement + source.substring(backgroundStart))
    }
}

tasks.named("preBuild").configure {
    dependsOn(prepareProtectedPuppyAssets, generateProtectedPuppySources)
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.json:json:20260814")
}

apply(from = rootProject.file("tools/seasonal.gradle.kts"))
