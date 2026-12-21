import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
}

val tomatoArm64 = providers.gradleProperty("tomatoArm64")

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
        versionCode = 4100
        versionName = "4.100"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val signingKeystore = rootProject.file("novelreader-signing.keystore")
    if (signingKeystore.exists()) {
        signingConfigs {
            create("novelreader") {
                storeFile = signingKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        debug {
            if (signingKeystore.exists()) {
                signingConfig = signingConfigs.getByName("novelreader")
            }
        }
        release {
            if (signingKeystore.exists()) {
                signingConfig = signingConfigs.getByName("novelreader")
            }
            optimization {
                enable = false
            }
        }
        if (tomatoArm64.isPresent) create("tomato") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            signingConfig = signingConfigs.getByName("novelreader")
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
val prepareTomato by tasks.registering(Sync::class) {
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
