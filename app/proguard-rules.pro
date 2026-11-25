# Project-specific R8 rules.
# Jetpack Compose and AndroidX ship their own consumer rules; nothing extra is
# needed in Phase 1. Add rules here only with a comment explaining why.

# Phase 5: JNI bridge to whisper.cpp. Native method names and the callback
# methods looked up from C++ must survive R8 shrinking and obfuscation.
-keepclasseswithmembernames,includedescriptorclasses class com.lectra.app.transcription.WhisperNative {
    native <methods>;
}
-keep interface com.lectra.app.transcription.WhisperNative$Callback { *; }
-keep class * implements com.lectra.app.transcription.WhisperNative$Callback {
    public void onProgress(int);
    public void onSegment(long, long, java.lang.String, float);
}
