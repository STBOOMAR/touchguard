package com.touchguard.app;

import android.graphics.drawable.Icon;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * 快捷设置磁贴：下拉通知栏即可一键开关屏蔽。
 *
 * <p>这是「随时关闭」的重要兜底通道之一——即使屏幕坏区正好压在应用图标上，也能从通知栏关掉。
 */
public class GuardTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        updateTile();
    }

    @Override
    public void onClick() {
        super.onClick();
        boolean enable = !Prefs.isEnabled(this);
        if (enable) {
            BlockerService.enable(this);
        } else {
            BlockerService.disable(this);
        }
        updateTile();
    }

    private void updateTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean enabled = Prefs.isEnabled(this);
        tile.setState(enabled ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(getString(R.string.tile_label));
        tile.setIcon(Icon.createWithResource(this, R.drawable.ic_tile));
        tile.updateTile();
    }
}
