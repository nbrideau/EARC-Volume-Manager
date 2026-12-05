package io.github.nbrideau.earcvolume;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;



/**
    Starts the guard service after boot (including direct boot) and after app updates.

    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
*/
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = String.valueOf(intent.getAction());
        EventLog.i("BootReceiver: " + action.substring(action.lastIndexOf('.') + 1)); // e.g. BOOT_COMPLETED
        VolumeGuardService.start(context, action.substring(action.lastIndexOf('.') + 1));
    }
}
