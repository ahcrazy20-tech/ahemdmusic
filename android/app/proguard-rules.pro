# Readable crash reports matter more than hidden names: shrink and optimise, never rename.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,*Annotation*

# Our own code is small and partly reached by name (widgets, services, saved enum names).
-keep class com.ahmedsoliman.asmusic.** { *; }

# NewPipe Extractor runs YouTube's player script in Rhino, which finds classes by name.
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**
-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
-dontwarn javax.annotation.**
-dontwarn com.google.re2j.**
-dontwarn org.jspecify.annotations.**
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }

# ONNX Runtime (the studio): its machine code creates these classes by name.
-keep class ai.onnxruntime.** { *; }
