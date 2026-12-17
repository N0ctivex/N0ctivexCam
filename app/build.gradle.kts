plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }
android {
    namespace = "com.noctivex.camera"
    compileSdk = 35
    defaultConfig { applicationId = "com.noctivex.camera"; minSdk = 30; targetSdk = 35; versionCode = 1; versionName = "1.0.0" }
    val releaseStore = System.getenv("N0CTIVEX_KEYSTORE")
    signingConfigs { if (!releaseStore.isNullOrBlank()) { create("production") { storeFile = file(releaseStore); storePassword = System.getenv("N0CTIVEX_STORE_PASSWORD"); keyAlias = System.getenv("N0CTIVEX_KEY_ALIAS"); keyPassword = System.getenv("N0CTIVEX_KEY_PASSWORD") } } }
    buildTypes { release { isMinifyEnabled = false; signingConfig = if (!releaseStore.isNullOrBlank()) signingConfigs.getByName("production") else signingConfigs.getByName("debug") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}
dependencies {
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    testImplementation("junit:junit:4.13.2")
}
