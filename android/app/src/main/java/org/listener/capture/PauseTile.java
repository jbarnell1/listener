package org.listener.capture;

import android.content.Intent;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public final class PauseTile extends TileService {
    @Override public void onStartListening() {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setState(CaptureService.active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(CaptureService.active ? "Pause Listener" : "Mic off");
        tile.updateTile();
    }

    @Override public void onClick() {
        if (CaptureService.active) {
            startService(new Intent(this, CaptureService.class).setAction("pause"));
            getQsTile().setState(Tile.STATE_INACTIVE);
            getQsTile().setLabel("Mic off");
            getQsTile().updateTile();
        }
    }
}
