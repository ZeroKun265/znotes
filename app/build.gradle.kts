plugins { id("com.android.application") }

android {
    namespace = "com.zerokun265.znotes"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.zerokun265.znotes"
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
