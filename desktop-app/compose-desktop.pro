# JBR discovers services and inspects all interface methods/annotations at runtime.
# Shrinking unused Keyboard API members makes the service unavailable after packaging.
-keep class com.jetbrains.** { *; }
-keep interface com.jetbrains.** { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# ZXing resolves the QR correction hint through Enum.valueOf, which needs values().
-keep enum com.google.zxing.qrcode.decoder.ErrorCorrectionLevel { *; }

# The serial port driver resolves Java classes and fields by name through JNI.
-keep class com.fazecast.jSerialComm.** { *; }
# The bundled Android backend is only used on Android, where these classes exist.
-dontwarn android.**

# JNA resolves its JNI entry points and native callbacks by reflection.
-keep class com.sun.jna.** { *; }
-keep interface org.digihori.pb.desktop.MacMenuCallback { *; }
