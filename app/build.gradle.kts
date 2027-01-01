// Moon KDS Android app. First version: Fresh KDS printer emulation and a diagnostic ticket screen.
plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.compose")
}

android {
    namespace = "com.moonwake.kds"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.moonwake.kds"
        // Moon Cloud relay, e.g. wss://staging.example.com/kds/relay (-PkdsCloudUrl=...). Empty = off.
        buildConfigField("String", "KDS_CLOUD_URL", "\"${providers.gradleProperty("kdsCloudUrl").getOrElse("")}\"")
        minSdk = 26          // Android 8.0: covers the URAO (Android 16), Galaxy Tab S6 Lite and Tab A11+
        targetSdk = 35
        versionCode = 7
        versionName = "0.3.2"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // BouncyCastle jars each carry these; not needed at run time.
        resources.excludes += "/META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        resources.excludes += "/META-INF/versions/*/module-info.class"
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:state"))
    implementation(project(":core:ingest"))
    implementation(project(":core:printer"))
    implementation(project(":core:engine"))
    implementation(project(":core:net"))

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Star label printer over USB-C (D-029)
    implementation("com.starmicronics:stario10:1.12.1") // newest that builds with compileSdk 35

    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
}
