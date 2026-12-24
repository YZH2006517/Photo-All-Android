# Photo All V0.5.0 R8 / ProGuard Rules (CC BY-NC 4.0)

# Keep line numbers for crash diagnostics while stripping original source file names
-renamesourcefileattribute SourceFile
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod

# 1. Native JNI bridge (libfilmjni.so: film_jni.cpp + digicam.cpp)
# FilmNative holds all JNI external methods AND static callback stage(String) called via GetStaticMethodID
-keep class org.photoall.film.engine.FilmNative {
    *;
}
-keep class org.photoall.tether.engine.TetherNative {
    *;
}
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# 2. WebView @JavascriptInterface bridges (Frame / Grain / Prism / LUT / 3D Cartridges / Receipt Printer)
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class studio.photoall.platform.Studio$Host {
    *;
}
-keep class org.photoall.film.archive.ArchiveReceiptPrinter$JsBridge {
    *;
}
-keep class org.photoall.film.ui.CartridgeSprites$Bridge {
    *;
}

# 3. Persisted enum serialization (.name / valueOf used in book.json, presets, export_queue, settings)
-keepclassmembers enum org.photoall.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
    <fields>;
}
-keepclassmembers enum studio.photoall.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
    <fields>;
}
-keepclassmembers enum xyz.photoall.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
    <fields>;
}

# 4. Application, multi-process service, and custom ContentProviders
-keep class org.photoall.film.PhotoAllApp { *; }
-keep class org.photoall.film.engine.GpuProbe$Probe { *; }
-keep class org.photoall.film.export.ExportService { *; }
-keep class org.photoall.tether.camera.TetherService { *; }
-keep class org.photoall.film.reel.Reel$Service { *; }
-keep class studio.photoall.folio.FolioFiles { *; }
-keep class studio.photoall.platform.PhotoOutbox { *; }

# 5. Embedded / third-party libraries
-keep class androidx.heifwriter.** { *; }
-keep class com.google.zxing.** { *; }
-keep class io.nayuki.qrcodegen.** { *; }
-dontwarn androidx.heifwriter.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
