-keep class com.appreplacer.app.** { *; }
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }

# 与微信内部 Parcelable 同名的协议类，R8 不能改包名/类名/字段。
-keep class com.tencent.mm.plugin.appbrand.launching.params.LaunchParcel { *; }
-keep class com.tencent.mm.plugin.appbrand.report.AppBrandStatObject { *; }
-keepclassmembers class com.tencent.mm.plugin.appbrand.launching.params.LaunchParcel {
    public static final android.os.Parcelable$Creator CREATOR;
}
-keepclassmembers class com.tencent.mm.plugin.appbrand.report.AppBrandStatObject {
    public static final android.os.Parcelable$Creator CREATOR;
}

-keep class com.elegantgeek.eglc.EgLog { *; }
