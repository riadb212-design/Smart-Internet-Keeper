
package com.smart.internetkeeper;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;
import android.os.Handler;
import android.os.Looper;

public class ScreenWakeTestReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {

        PowerManager powerManager =
                (PowerManager) context.getSystemService(
                        Context.POWER_SERVICE
                );

        if (powerManager == null) return;

        PowerManager.WakeLock wakeLock =
                powerManager.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                        "SmartInternetKeeper:ScreenWakeTest"
                );

        wakeLock.setReferenceCounted(false);
        wakeLock.acquire(10000);

        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (wakeLock.isHeld()) {
                wakeLock.release();
            }
        }, 8000);
    }
}
