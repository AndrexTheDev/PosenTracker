# Room: keep generated implementations and entity fields.
-keep class de.posentracker.app.data.db.** { *; }
-dontwarn androidx.room.**

# CameraX: keep interop / Camera2 extensions.
-keep class androidx.camera.camera2.interop.** { *; }

# OkHttp: keep for release builds.
-dontwarn okhttp3.**
