import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

val tomatoArm64 = providers.gradleProperty("tomatoArm64")

android {
    namespace = "com.wjnocal.novelreader"
    compileSdk {
        version = release(37)
    }

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "com.wjnocal.novelreader"
        minSdk = 24
        targetSdk = 37
        versionCode = 4250
        versionName = "4.250"
        buildConfigField("boolean", "TOMATO_BUILD", "false")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val signingFile = File(System.getProperty("user.home"), ".config/zeroria-android/signing.properties")
    val localSigning = if (signingFile.isFile) {
        val settings = Properties().apply {
            signingFile.reader(Charsets.UTF_8).use { load(it) }
        }
        fun required(name: String) = settings.getProperty(name)?.takeIf { it.isNotBlank() }
            ?: error("Missing $name in $signingFile")

        val keystore = rootProject.file(required("storeFile"))
        if (keystore.isFile) signingConfigs.create("novelreader") {
            storeFile = keystore
            storePassword = required("storePassword")
            keyAlias = required("keyAlias")
            keyPassword = settings.getProperty("keyPassword", storePassword)
        } else null
    } else null

    buildTypes {
        debug {
            // Use a separate Android sandbox for destructive multi-device sync fixtures.
            if (providers.gradleProperty("isolatedDavTest").isPresent) {
                applicationIdSuffix = ".davqa.guidecheck.preview"
            } else if (localSigning != null) signingConfig = localSigning
        }
        release {
            if (localSigning != null) signingConfig = localSigning
            optimization {
                enable = false
            }
        }
        if (tomatoArm64.isPresent) create("tomato") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            signingConfig = requireNotNull(localSigning) { "Configure a valid keystore in $signingFile for Tomato" }
            buildConfigField("boolean", "TOMATO_BUILD", "true")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    if (tomatoArm64.isPresent) {
        sourceSets.getByName("tomato").jniLibs.directories.add("build/tomato-libs")
        packaging.jniLibs.useLegacyPackaging = true
        packaging.jniLibs.keepDebugSymbols += "**/libtomato.so"
    }
}

// Only the opt-in local build packages the separately downloaded Android ARM64 executable.
val prepareTomato = tasks.register<Sync>("prepareTomato") {
    val binary = tomatoArm64.map { File(it) }
    from(binary) {
        into("arm64-v8a")
        rename { "libtomato.so" }
    }
    into(layout.buildDirectory.dir("tomato-libs"))
    doFirst {
        val input = binary.orNull
        require(input != null && input.isFile) { "Set -PtomatoArm64=/absolute/path/to/TomatoNovelDownloader-Android_arm64-v2.5.2" }
        val sum = MessageDigest.getInstance("SHA-256").digest(input.readBytes())
        require(sum.joinToString("") { "%02x".format(it) } ==
            "d78bf76aac0e83a42f99ac914b55df84d7d50c784d32753e5a041a2abfbd4bc9") { "Unexpected Tomato binary" }
    }
}
tasks.matching { it.name == "preTomatoBuild" }.configureEach { dependsOn(prepareTomato) }

dependencies {
    implementation(libs.activity.ktx)
    implementation(libs.appcompat)
    implementation(libs.lifecycle.runtime)
    implementation(libs.coordinatorlayout)
    implementation(libs.constraintlayout)
    implementation(libs.drawerlayout)
    implementation(libs.recyclerview)
    implementation(libs.material)
    implementation(libs.room.runtime)
    annotationProcessor(libs.room.compiler)
    implementation(libs.jsoup)
    implementation(libs.okhttp)
    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.json)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ext.junit)
}

tasks.withType<Test>().configureEach {
    systemProperty("novelreader.liveProbe", providers.gradleProperty("liveProbe").orElse("false").get())
    systemProperty("novelreader.probeSources", providers.gradleProperty("probeSources").orElse("shuhaige,biquge365,d8zw,bqginfo").get())
}

// Keep the offline copies in sync with the repository notices.
val noticeAssets = "build/generated/noticeAssets"
val prepareNotices = tasks.register<Sync>("prepareNotices") {
    from(rootProject.projectDir) {
        include("LICENSE", "NOTICE", "THIRD_PARTY_NOTICES")
        into("licenses")
    }
    into(noticeAssets)
}
android.sourceSets.getByName("main").assets.directories.add(noticeAssets)
tasks.named("preBuild").configure { dependsOn(prepareNotices) }
