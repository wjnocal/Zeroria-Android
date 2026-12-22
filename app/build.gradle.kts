import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.wjnocal.novelreader"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "com.wjnocal.novelreader"
        minSdk = 24
        targetSdk = 36
        versionCode = 4110
        versionName = "4.110"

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
            if (localSigning != null) signingConfig = localSigning
        }
        release {
            if (localSigning != null) signingConfig = localSigning
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.activity.ktx)
    implementation(libs.appcompat)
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
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.json:json:20240303")
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ext.junit)
}

tasks.withType<Test>().configureEach {
    systemProperty("novelreader.liveProbe", providers.gradleProperty("liveProbe").orElse("false").get())
    systemProperty("novelreader.probeSources", providers.gradleProperty("probeSources").orElse("shuhaige,biquge365,d8zw,bqginfo").get())
}

// Keep the offline copies in sync with the repository notices.
val noticeAssets = "build/generated/noticeAssets"
val prepareNotices by tasks.registering(Sync::class) {
    from(rootProject.projectDir) {
        include("LICENSE", "NOTICE", "THIRD_PARTY_NOTICES")
        into("licenses")
    }
    into(noticeAssets)
}
android.sourceSets.getByName("main").assets.directories.add(noticeAssets)
tasks.named("preBuild").configure { dependsOn(prepareNotices) }
