plugins { id("com.android.application") }

android {
    namespace = "com.zerokun265.znotes"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.zerokun265.znotes"
        minSdk = 26
        targetSdk = 36
        versionCode = 12
        versionName = "0.4"
        manifestPlaceholders["gdriveOAuthScheme"] = "com.googleusercontent.apps.656853387859-dh7ta61plptcailvsbjlbo37llfadm3b"
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    implementation("com.google.android.material:material:1.14.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
}
