# Room: keep generated implementations and entity fields.
-keep class de.posentracker.app.data.db.** { *; }
-dontwarn androidx.room.**

# CameraX: keep interop / Camera2 extensions.
-keep class androidx.camera.camera2.interop.** { *; }

# OkHttp: keep for release builds.
-dontwarn okhttp3.**

# OpenCV (Apache-2.0): JNI binds native methods by class/method name and
# OpenCVLoader touches classes reflectively — forbid R8 renaming/stripping
# (OpenCV Android guidance). The AAR classes are largely reachable anyway;
# this guards the reflective/JNI corners (TrackerNano, DNN detection).
-keep class org.opencv.** { *; }
-keepattributes Signature
-dontwarn org.opencv.**
