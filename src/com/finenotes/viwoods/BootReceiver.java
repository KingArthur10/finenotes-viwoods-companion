package com.finenotes.viwoods;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Starts the companion when the tablet starts, so it is there before FineNotes asks. */
public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) CompanionService.start(context);
    }
}
