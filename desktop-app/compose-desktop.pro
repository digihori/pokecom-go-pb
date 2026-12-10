# JBR discovers services and inspects all interface methods/annotations at runtime.
# Shrinking unused Keyboard API members makes the service unavailable after packaging.
-keep class com.jetbrains.** { *; }
-keep interface com.jetbrains.** { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# ZXing resolves the QR correction hint through Enum.valueOf, which needs values().
-keep enum com.google.zxing.qrcode.decoder.ErrorCorrectionLevel { *; }
