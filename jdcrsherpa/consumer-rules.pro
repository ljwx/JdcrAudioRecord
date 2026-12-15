# sherpa-onnx 通过 JNI 查找这些类和 native 方法，避免宿主 R8 改名。
-keep class com.k2fsa.sherpa.onnx.** { *; }
