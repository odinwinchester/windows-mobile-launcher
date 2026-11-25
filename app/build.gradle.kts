plugins {
    id("com.android.application")
    kotlin("android")
}
fun releaseEnv(name: String) = providers.environmentVariable("LIMIAR_$name").orNull.orEmpty()
fun driveId(name: String) = releaseEnv(name).also {
    require(it.isEmpty() || Regex("[A-Za-z0-9_-]{10,128}").matches(it)) { "ID do Drive inválido: $name" }
}
val signingPath = releaseEnv("KEYSTORE_PATH")
val storePasswordValue = releaseEnv("STORE_PASSWORD")
val keyPasswordValue = releaseEnv("KEY_PASSWORD")
val keyAliasValue = releaseEnv("KEY_ALIAS")
val metadataId = driveId("UPDATE_METADATA_ID")
val apkId = driveId("UPDATE_APK_ID")

android {
    namespace = "com.odinwinchester.windowshome"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    buildFeatures { buildConfig = true }
    defaultConfig {
        applicationId = "com.odinwinchester.windowshome"
        minSdk = 29
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0-beta.1"
        buildConfigField("String", "UPDATE_METADATA_ID", "\"$metadataId\"")
        buildConfigField("String", "UPDATE_APK_ID", "\"$apkId\"")
        testInstrumentationRunner = "com.odinwinchester.windowshome.LauncherStartupTest"
    }
    if (listOf(signingPath, storePasswordValue, keyPasswordValue, keyAliasValue).all { it.isNotBlank() }) {
        signingConfigs.create("official") {
            storeFile = file(signingPath)
            storeType = "PKCS12"
            storePassword = storePasswordValue
            keyPassword = keyPasswordValue
            keyAlias = keyAliasValue
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("official")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { abortOnError = true }
}
kotlin { jvmToolchain(21) }
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}

val verifyOfficialRelease by tasks.registering {
    doLast {
        check(listOf(signingPath, storePasswordValue, keyPasswordValue, keyAliasValue).all { it.isNotBlank() }) {
            "Configure a assinatura oficial LIMIAR antes de gerar a Release."
        }
        check(metadataId.isNotEmpty() && apkId.isNotEmpty() && metadataId != apkId) {
            "Configure os dois IDs permanentes de distribuição no Drive."
        }
    }
}
tasks.matching { it.name in setOf("packageRelease", "packageReleaseBundle") }.configureEach {
    dependsOn(verifyOfficialRelease)
}
