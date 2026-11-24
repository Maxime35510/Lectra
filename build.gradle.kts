// Top-level build file. Plugins are declared here (not applied) so that every
// module shares a single classloader and a single, pinned set of versions.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
