plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Firebase (Firebase_Integration deck): the Google Services plugin needs app/google-services.json,
// which you download from the Firebase console. Until that file exists the plugin is skipped,
// so the app still builds and the History screen explains that cloud sync is not configured.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

// Base URL of the notes REST server used by the Retrofit CRUD feature (see notes-server/README.md).
// 10.0.2.2 is how the Android emulator reaches localhost on your computer.
// Override it in gradle.properties, e.g. notesBaseUrl=http://192.168.1.20:3000/
val notesBaseUrl: String =
    (project.findProperty("notesBaseUrl") as String?) ?: "http://10.0.2.2:3000/"

android {
    namespace = "com.example.apkinspector"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.apkinspector"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "NOTES_BASE_URL", "\"$notesBaseUrl\"")
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    // Retrofit (Coroutines_&_Retrofit and Retrofit_CRUD decks)
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.gson)

    // Firebase Authentication + Cloud Firestore (Firebase_Integration deck)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    // Lets suspend functions await Firebase Tasks: task.await()
    implementation(libs.kotlinx.coroutines.play.services)

    // Room: local analysis history (DataPersistence deck)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // DEX parsing (dexlib2) and smali output (baksmali)
    implementation(libs.smali.dexlib2)
    implementation(libs.smali.baksmali)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}