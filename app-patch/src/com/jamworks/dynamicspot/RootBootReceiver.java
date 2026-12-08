package com.jamworks.dynamicspot;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class RootBootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) {
            return;
        }
        final Context appCtx = context.getApplicationContext();
        if (!RootManager.isAlwaysOnEnabled(appCtx)) {
            return;
        }
        final PendingResult pendingResult = goAsync();
        RootManager.ROOT_EXEC.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    RootManager.performKeepAliveTick(appCtx, true);
                    RootKeepAliveService.start(appCtx);
                } catch (Throwable ignored) {
                } finally {
                    try {
                        pendingResult.finish();
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
    }
}
