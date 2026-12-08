package com.jamworks.dynamicspot;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

public class RootKeepAliveService extends Service {
    private static final int NOTIFICATION_ID = 29101;
    private static final int ALARM_REQUEST_CODE = 29102;
    private static final int SMALL_ICON_RES_ID = 0x7f080168; // R.drawable.notific_icon
    private static final long TICK_INTERVAL_MS = 60000L;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private int mTickCount = 0;

    private final Runnable mWatchdogRunnable = new Runnable() {
        @Override
        public void run() {
            Context appCtx = getApplicationContext();
            if (!RootManager.isAlwaysOnEnabled(appCtx)) {
                stopForeground(true);
                stopSelf();
                return;
            }
            boolean heavy = (mTickCount % 10 == 0);
            mTickCount++;
            RootManager.performKeepAliveTickAsync(appCtx, heavy);
            mHandler.postDelayed(this, TICK_INTERVAL_MS);
        }
    };

    public static void start(Context ctx) {
        if (ctx == null) {
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        if (!RootManager.isAlwaysOnEnabled(appCtx)) {
            return;
        }
        Intent intent = new Intent(appCtx, RootKeepAliveService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                appCtx.startForegroundService(intent);
            } else {
                appCtx.startService(intent);
            }
        } catch (Throwable t) {
            scheduleAlarm(appCtx, 2000L);
            RootManager.ROOT_EXEC.execute(new Runnable() {
                @Override
                public void run() {
                    String comp = RootManager.PKG + "/com.jamworks.dynamicspot.RootKeepAliveService";
                    RootManager.runRootScript(
                            "am start-foreground-service -n " + comp + " 2>/dev/null || " +
                            "am startservice -n " + comp + " 2>/dev/null || true\ntrue\n"
                    );
                }
            });
        }
    }

    public static void stop(Context ctx) {
        if (ctx == null) {
            return;
        }
        Context appCtx = ctx.getApplicationContext();
        cancelAlarm(appCtx);
        try {
            appCtx.stopService(new Intent(appCtx, RootKeepAliveService.class));
        } catch (Throwable ignored) {
        }
    }

    public static void scheduleAlarm(Context ctx, long delayMs) {
        if (ctx == null) {
            return;
        }
        Context appCtx = ctx.getApplicationContext();
        try {
            AlarmManager am = (AlarmManager) appCtx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) {
                return;
            }
            Intent intent = new Intent(appCtx, RootBootReceiver.class);
            intent.setAction(RootManager.ACTION_KEEPALIVE_TICK);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getBroadcast(appCtx, ALARM_REQUEST_CODE, intent, flags);
            long triggerAt = System.currentTimeMillis() + delayMs;
            if (Build.VERSION.SDK_INT >= 23) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void cancelAlarm(Context ctx) {
        if (ctx == null) {
            return;
        }
        Context appCtx = ctx.getApplicationContext();
        try {
            AlarmManager am = (AlarmManager) appCtx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) {
                return;
            }
            Intent intent = new Intent(appCtx, RootBootReceiver.class);
            intent.setAction(RootManager.ACTION_KEEPALIVE_TICK);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getBroadcast(appCtx, ALARM_REQUEST_CODE, intent, flags);
            am.cancel(pi);
        } catch (Throwable ignored) {
        }
    }

    private void ensureForeground() {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) {
                    NotificationChannel channel = new NotificationChannel(
                            RootManager.KEEP_ALIVE_CHANNEL_ID,
                            "dynamicSpot Root \u4fdd\u6d3b",
                            NotificationManager.IMPORTANCE_MIN
                    );
                    channel.setShowBadge(false);
                    channel.setSound(null, null);
                    channel.enableLights(false);
                    channel.enableVibration(false);
                    nm.createNotificationChannel(channel);
                }
            }

            Intent launchIntent = new Intent(this, SettingsHome.class);
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
            PendingIntent contentIntent = PendingIntent.getActivity(this, 0, launchIntent, piFlags);

            Notification.Builder builder;
            if (Build.VERSION.SDK_INT >= 26) {
                builder = new Notification.Builder(this, RootManager.KEEP_ALIVE_CHANNEL_ID);
            } else {
                builder = new Notification.Builder(this);
            }
            Notification notif = builder
                    .setContentTitle("dynamicSpot Root \u4fdd\u6d3b\u8fd0\u884c\u4e2d")
                    .setContentText("\u5df2\u901a\u8fc7 Root \u5b88\u62a4\u901a\u77e5\u4e0e\u7075\u52a8\u5c9b\u670d\u52a1")
                    .setSmallIcon(SMALL_ICON_RES_ID)
                    .setOngoing(true)
                    .setContentIntent(contentIntent)
                    .build();

            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notif, 0x40000000);
            } else {
                startForeground(NOTIFICATION_ID, notif);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureForeground();
        mTickCount = 0;
        mHandler.removeCallbacks(mWatchdogRunnable);
        mHandler.post(mWatchdogRunnable);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!RootManager.isAlwaysOnEnabled(this)) {
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        ensureForeground();
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        if (RootManager.isAlwaysOnEnabled(this)) {
            scheduleAlarm(getApplicationContext(), 3000L);
            RootManager.onServiceDisconnectedOrDestroyed(getApplicationContext());
        }
    }

    @Override
    public void onDestroy() {
        mHandler.removeCallbacks(mWatchdogRunnable);
        super.onDestroy();
        if (RootManager.isAlwaysOnEnabled(this)) {
            scheduleAlarm(getApplicationContext(), 3000L);
            RootManager.onServiceDisconnectedOrDestroyed(getApplicationContext());
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
