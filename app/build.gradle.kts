plugins { id("com.android.application") version "9.5.3" }

android {
    namespace = "com.telaponte"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.telaponte"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
