# ML Kit (photo text reader) creates these by name at startup. Without the constructors, reading a photo crashes in release builds only.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
