import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.bouncycastle)
    implementation(libs.zxing)
    api(libs.serialization.json)
    api(libs.coroutines)
    testImplementation(libs.junit)
}

tasks.test {
    inputs.property("live", providers.environmentVariable("SPECTRA_LIVE").orElse(""))
    testLogging.showStandardStreams = true
}
