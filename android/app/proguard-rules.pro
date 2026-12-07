# R8 full mode is enabled by default from AGP 8.  The rules below keep the JNI
# surface intact: native code looks these members up by name and signature.

# NativeEngine: every `external fun` and the companion are called from C++.
-keepclasseswithmembernames class com.nazatric.extractxiso.core.NativeEngine {
    native <methods>;
}
-keep class com.nazatric.extractxiso.core.NativeEngine { *; }

# StorageBridge.invoke(int, String?, String?, long) is the single entry point the
# native SAF platform resolves with GetMethodID.
-keep class com.nazatric.extractxiso.storage.StorageBridge {
    java.lang.Object invoke(int, java.lang.String, java.lang.String, long);
}
-keep class com.nazatric.extractxiso.storage.StorageBridge { *; }

# JobSpec is read field by field from JNI, so names and types must survive.
-keepclassmembers class com.nazatric.extractxiso.core.JobSpec {
    <fields>;
}
-keep class com.nazatric.extractxiso.core.JobSpec { *; }

# The progress callback is called through its interface method ids.
-keep interface com.nazatric.extractxiso.core.ProgressListener { *; }
-keepclassmembers class * implements com.nazatric.extractxiso.core.ProgressListener {
    <methods>;
}

# Keep annotations used by Compose/DataStore reflection based code.
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
