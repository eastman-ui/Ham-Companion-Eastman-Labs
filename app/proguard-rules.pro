# ML Kit (photo text reader) creates these by name at startup. Without the constructors, reading a photo crashes in release builds only.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
# BRouter reads its version from this class's package. Moved out of its package, planning a hike crashes in release builds only.
-keepnames class btools.router.OsmTrack
