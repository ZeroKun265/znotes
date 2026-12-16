plugins { id("com.android.application") }

android {
    namespace = "org.opennote.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.opennote.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    implementation("com.google.android.material:material:1.14.0")
}
