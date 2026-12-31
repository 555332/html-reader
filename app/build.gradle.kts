plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.local.htmlreader"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.local.htmlreader"
        minSdk = 26
        targetSdk = 37
        versionCode = 3
        versionName = "2.0.0"
        testInstrumentationRunner = "com.local.htmlreader.AcceptanceInstrumentation"

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    sourceSets["main"].java.srcDir("../shared/src/main/kotlin")
    sourceSets["androidTest"].assets.srcDir(layout.buildDirectory.dir("generated/acceptanceAssets"))
    val releaseStore = System.getenv("ANDROID_KEYSTORE_PATH")
    if (!releaseStore.isNullOrBlank()) {
        signingConfigs.create("production") {
            storeFile = file(releaseStore)
            storePassword = requireNotNull(System.getenv("ANDROID_KEYSTORE_PASSWORD"))
            keyAlias = requireNotNull(System.getenv("ANDROID_KEY_ALIAS"))
            keyPassword = requireNotNull(System.getenv("ANDROID_KEY_PASSWORD"))
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("production")
            isMinifyEnabled = true
            isShrinkResources = true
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

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

val prepareAcceptanceAssets by tasks.registering(Sync::class) {
    val fixtureRoot = System.getenv("JINGYUE_QA_FIXTURES")?.let(::file)
        ?: rootProject.file("qa/build/fixtures")
    from(fixtureRoot) { include("sample.*", "scan.pdf", "large.pdf", "manifest.json") }
    into(layout.buildDirectory.dir("generated/acceptanceAssets/acceptance"))
}
tasks.matching { it.name == "mergeDebugAndroidTestAssets" }.configureEach {
    dependsOn(prepareAcceptanceAssets)
}

tasks.withType<Test>().configureEach {
    System.getenv("ROBOLECTRIC_SDK_DIR")?.let { systemProperty("robolectric.dependency.dir", it) }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.core)

    implementation(libs.androidx.webkit)
    implementation(libs.bundles.markdown)
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
