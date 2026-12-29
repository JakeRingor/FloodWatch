import java.util.Properties
import com.android.build.api.variant.impl.VariantOutputImpl

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.serialization)
}

// ── Load local.properties ──
val localProperties = Properties().apply {
    val localPropsFile = rootProject.file("local.properties")
    if (localPropsFile.exists()) {
        load(localPropsFile.inputStream())
    }
}

// No filter by default: Android Studio and normal builds stay universal.
val residentAbi = providers.gradleProperty("residentAbi").orNull?.also {
    require(it in setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")) { "Unsupported residentAbi" }
}

android {
    namespace = "com.example.floodwatch"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.example.floodwatch"
        minSdk = 26
        residentAbi?.let { ndk.abiFilters.add(it) }
        targetSdk = 37
        versionCode = 5
        versionName = "1.2.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // ── Maps API Key ──
        manifestPlaceholders["mapsApiKey"] = localProperties.getProperty("MAPS_API_KEY") ?: ""

        // ── BuildConfig Fields ──
        buildConfigField("String", "OPENWEATHER_API_KEY", "\"${localProperties.getProperty("OPENWEATHER_API_KEY") ?: ""}\"")
        buildConfigField("String", "SUPABASE_URL", "\"${localProperties.getProperty("SUPABASE_URL") ?: ""}\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"${localProperties.getProperty("SUPABASE_ANON_KEY") ?: ""}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
    androidResources {
        // The wheel detector is already a binary model. Avoid wasting build
        // time and memory trying to compress the 122 MB ONNX asset.
        noCompress += listOf("onnx", "tflite")
    }
}

// Give generated APKs a clear, shareable filename instead of app-debug.apk.
androidComponents {
    // Smaller debug APK transfers; Android extracts the device's libraries on
    // install. Keep release packaging unchanged for direct native loading.
    onVariants(selector().withBuildType("debug")) { variant ->
        variant.packaging.jniLibs.useLegacyPackaging.set(true)
    }
    onVariants(selector().all()) { variant ->
        variant.outputs.forEach { output ->
            (output as? VariantOutputImpl)?.outputFileName?.set(
                residentAbi?.let { "FloodWatch-$it.apk" } ?: "FloodWatch.apk"
            )
        }
    }
}

if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}



dependencies {
    implementation(libs.onnxruntimeandroid)
    implementation(libs.litert)
    // Standard Android Libraries
    implementation(libs.androidx.core.ktx)
    implementation(libs.swiperefreshlayout)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.lifecycleviewmodelktx)
    implementation(libs.lifecyclelivedataktx)
    implementation(libs.playservicesmaps)
    implementation(libs.playserviceslocation)
    implementation(libs.gridlayout)
    implementation(libs.exifinterface)
    implementation(libs.glide)

    // FCM is used only for delivery; Supabase remains the app database/backend.
    implementation(platform(libs.firebasebom))
    implementation(libs.firebasemessaging)

    // In-app camera preview and full-resolution capture
    implementation(libs.cameracore)
    implementation(libs.cameracamera2)
    implementation(libs.cameralifecycle)
    implementation(libs.cameraview)


    implementation(platform(libs.supabase.bom))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.supabase.auth)
    implementation(libs.supabase.postgrest)
    implementation(libs.supabase.realtime)
    implementation(libs.supabase.storage)
    // Supabase Realtime needs WebSockets in addition to the REST transport.
    implementation(libs.ktor.client.okhttp)

    // OpenWeather API and hourly precipitation data.
    implementation(libs.retrofit)
    implementation(libs.convertergson)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinxcoroutinestest)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
