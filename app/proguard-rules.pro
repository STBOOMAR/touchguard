# 个人自用版本默认不混淆（minifyEnabled=false），此文件留作发布时启用。
# 若将来开启 minify，需保留以下类（反射/系统回调入口）：
-keep class com.touchguard.app.MainActivity { *; }
-keep class com.touchguard.app.BlockerService { *; }
-keep class com.touchguard.app.BootReceiver { *; }
-keep class com.touchguard.app.GuardTileService { *; }
