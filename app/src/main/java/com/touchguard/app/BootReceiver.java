package com.touchguard.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机自启 / 应用更新后自启（仅在用户开启「开机自动启动」且总开关为开时生效）。 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String a = intent != null ? intent.getAction() : null;
        if (a == null) return;

        if (Intent.ACTION_BOOT_COMPLETED.equals(a)) {
            if (Prefs.isEnabled(context) && Prefs.isBootAutostart(context)) {
                BlockerService.start(context);
            }
        } else if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) {
            // 覆盖安装后：只要开关是开的就恢复常驻，避免升级后屏蔽悄悄失效。
            if (Prefs.isEnabled(context)) {
                BlockerService.start(context);
            }
        }
    }
}
