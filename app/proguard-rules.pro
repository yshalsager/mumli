# JNI resolves TinyAsr by name; instrumentation reflects app state and subclasses the IME.
# Keep this small app surface stable while shrinking/optimizing the much larger dependency graph.
-keep class dev.tinyasr.app.** { *; }
