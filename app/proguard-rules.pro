-keep class com.noonomyen.qrcodekeeper.ocr.NcnnOcrBackend { *; }
-keep class com.google.zxing.qrcode.decoder.ExactQrDecoder { *; }
-keep class com.google.zxing.qrcode.decoder.ExactQrDecoder$* { *; }
-keep class com.google.zxing.qrcode.encoder.ExactQrEncoder { *; }
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int i(...);
    public static int v(...);
}
