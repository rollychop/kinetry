# MediaPipe Tasks uses reflection and JNI; keep its classes and the protobuf messages it reads.
# This covers the GPU delegate too (com.google.mediapipe.framework / tasks.core.Delegate: in tasks-vision
# itself, no other library).
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
# Flogger inspects the call stack in FluentLogger.forEnclosingClass() with a fixed skip count;
# R8 renaming or inlining StackBasedCallerFinder.findLoggingClass() crashes Graph.<clinit>().
-keep class com.google.common.flogger.** { *; }
-dontwarn com.google.mediapipe.**
-dontwarn com.google.protobuf.**
-dontwarn com.google.auto.value.**
-dontwarn javax.lang.model.**
-dontwarn com.google.errorprone.annotations.**
