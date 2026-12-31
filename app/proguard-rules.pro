# sherpa-onnx is reached from native code (JNI): keep its classes and members as they are
-keep class com.k2fsa.sherpa.onnx.** { *; }

# MessagePack calls Class.forName and getDeclaredConstructor on Android (voicebar-f4p8).
-keep class org.msgpack.core.buffer.MessageBufferU {
    <init>(byte[], int, int);
    <init>(java.nio.ByteBuffer);
}
# Both constructors are looked up, but FishFrames packs/unpacks heap arrays only.
# Only MessagePack's unused direct-buffer path calls this desktop-only interface.
-dontwarn sun.nio.ch.DirectBuffer

# the swipe models' key mask: ExecuTorch's native code reads it through Tensor's methods by name
-keep class com.ryderdavid.voicebar.swipe.BoolTensor { *; }

# fbjni (under ExecuTorch) ships no keep rules, but its native side finds its Java classes by name
# when ExecuTorch loads (HybridData's destructor, exceptions, threads): stripped, the keyboard
# process aborted the moment the swipe models started loading
-keep class com.facebook.jni.** { *; }
-keep @com.facebook.jni.annotations.DoNotStrip class * { *; }
-keepclassmembers class * { @com.facebook.jni.annotations.DoNotStrip *; }
-keep class com.facebook.soloader.** { *; }

# LiteRT-LM (the cleanup model on the phone): its native side calls back into these classes by name,
# and it reads its configs and messages through Gson and Kotlin reflection
-keep class com.google.ai.edge.litertlm.** { *; }
-dontwarn com.google.ai.edge.litertlm.**
