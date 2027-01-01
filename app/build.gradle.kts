import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val local: Properties = providers.fileContents(rootProject.layout.projectDirectory.file("local.properties")).asText
    .map { text -> Properties().apply { load(text.reader()) } }
    .getOrElse(Properties())

fun local(name: String): String = local.getProperty(name, "").trim()

android {
    namespace = "pl.adixlink.spectra"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "pl.adixlink.spectra"
        minSdk = 33
        targetSdk = 37
        versionCode = 45
        versionName = "0.33.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "API", "\"${local("api.server")}\"")
        buildConfigField("String", "NAMES", "\"${local("names.servers")}\"")
        buildConfigField("String", "RELAY", "\"${local("link.relay")}\"")
    }

    signingConfigs {
        if (local("signing.password").isNotEmpty()) create("own") {
            storeFile = rootProject.file(local("signing.file"))
            storePassword = local("signing.password")
            keyAlias = "spectra"
            keyPassword = local("signing.password")
        }
    }

    buildTypes {
        debug {
            manifestPlaceholders["label"] = "Spectra Test"
            buildConfigField("boolean", "TEST_NETWORK", "true")
            buildConfigField("String", "PAY_HOSTS", "\"${local("pay.hosts.test")}\"")
        }
        release {
            applicationIdSuffix = ".wallet"
            manifestPlaceholders["label"] = "Spectra"
            signingConfig = signingConfigs.findByName("own")
            buildConfigField("boolean", "TEST_NETWORK", "false")
            buildConfigField("String", "PAY_HOSTS", "\"${local("pay.hosts")}\"")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "org/bouncycastle/pqc/**", "org/bouncycastle/x509/**")
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.compose)
    implementation(libs.camera.camera2)
    implementation(libs.camera.view)
    implementation(libs.mwa.walletlib)
    implementation(libs.webkit)
    implementation(libs.coil.compose)
    implementation(libs.coil.network)
    implementation(libs.okhttp)
    androidTestImplementation(project(":core"))
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.ext)
    androidTestImplementation(libs.mwa.clientlib)
    androidTestImplementation(libs.bouncycastle)
    debugImplementation(libs.compose.ui.test.manifest)
}
