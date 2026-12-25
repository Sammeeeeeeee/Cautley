plugins { id("com.android.application") }

android {
    namespace = "app.cautley.tester"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        minSdk = 36
        targetSdk = 37
        versionCode = 1
        versionName = "1"
    }
}
