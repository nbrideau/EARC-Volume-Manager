package io.github.nbrideau.earcvolume;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Starts the guard service after boot (including direct boot) and after app updates. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Log.i("EarcVolume", "BootReceiver: " + intent.getAction());
        VolumeGuardService.start(context);
    }
}
