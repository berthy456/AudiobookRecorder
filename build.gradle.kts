plugins {
    id("com.android.application") version "8.3.0" apply false
    id("org.jetbrains.kotlin.android") version "2.0.10" apply false
    id("com.android.library") version "8.3.0" apply false
    id("org.jetbrains.kotlin.kapt") version "2.0.0" apply false
    id("com.google.dagger.hilt.android") version "2.48" apply false
}
// Improved version
tasks.register("clean", Delete::class) {
    delete(rootProject.layout.buildDirectory)
}