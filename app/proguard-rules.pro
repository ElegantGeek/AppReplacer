# 入口组件（AndroidManifest 声明，由系统实例化）：保留类与生命周期回调。
-keep class com.elegantgeek.appreplacer.App { public protected *; }
-keep class com.elegantgeek.appreplacer.HomeActivity { public protected *; }
-keep class com.elegantgeek.appreplacer.PinRequestActivity { public protected *; }
-keep class com.elegantgeek.appreplacer.ShortcutActivity { public protected *; }
-keep class com.elegantgeek.appreplacer.SwapService { public protected *; }
-keep class com.elegantgeek.appreplacer.UpdateFileProvider { public protected *; }

# Shizuku SDK 与绑定 Provider。
-keep class rikka.shizuku.** { public protected *; }
-keep class moe.shizuku.** { public protected *; }

# EGLC JNI 门面：native 符号按类/方法名绑定。
-keep class com.elegantgeek.eglc.EgLog { public protected *; }