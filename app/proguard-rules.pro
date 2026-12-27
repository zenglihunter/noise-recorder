# Keep application entry points and data models clean under R8
-keep class com.noiserecorder.app.NoiseRecorderApp { *; }
-keep class com.noiserecorder.app.MainActivity { *; }
-keep class com.noiserecorder.app.service.RecordingService { *; }
-keep class com.noiserecorder.app.model.** { *; }
-dontwarn org.json.**
