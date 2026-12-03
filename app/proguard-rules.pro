# The native MediaPipe task library looks up framework and packet classes through JNI.
-keep class com.google.mediapipe.** { *; }
# The packaged task does not expose optional graph templates or profiling.
-dontwarn com.google.mediapipe.proto.CalculatorProfileProto$CalculatorProfile
-dontwarn com.google.mediapipe.proto.GraphTemplateProto$CalculatorGraphTemplate
# Flogger finds calling classes by walking the unobfuscated stack.
-keep class com.google.common.flogger.** { *; }
# Protocol Buffers' runtime reads generated message fields by their declared name.
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }
