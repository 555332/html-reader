import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    application
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

version = "2.1.4"

application {
    applicationName = "JingYue"
    mainClass.set("com.local.htmlreader.desktop.MainKt")
    applicationDefaultJvmArgs = listOf("-Dfile.encoding=UTF-8")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
    sourceSets.main { kotlin.srcDir("../shared/src/main/kotlin") }
}

dependencies {
    val javafxVersion = "21.0.9"
    for (module in listOf("base", "graphics", "controls", "media", "web", "swing")) {
        implementation("org.openjfx:javafx-$module:$javafxVersion:win") { isTransitive = false }
    }
    implementation(libs.bundles.markdown)
    implementation(libs.kotlinx.serialization.json)
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("org.apache.pdfbox:pdfbox:3.0.5")
    runtimeOnly("org.xerial:sqlite-jdbc:3.49.1.0")
    testImplementation(libs.junit)
}
