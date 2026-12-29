-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

-keep class com.shivamnotmee.ks.pdf.PdfPageCanvasView {
    public <init>(android.content.Context, android.util.AttributeSet);
}

-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int i(...);
    public static int d(...);
}
