package com.jamworks.dynamicspot;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.preference.PreferenceManager;
import android.service.notification.StatusBarNotification;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class RootManager {
    public static final String PKG = "com.jamworks.dynamicspot";
    public static final String NOTIF_COMPONENT = "com.jamworks.dynamicspot/com.jamworks.dynamicspot.NotificationObserverSpot";
    public static final String ACC_COMPONENT = "com.jamworks.dynamicspot/com.jamworks.dynamicspot.OverlayServiceSpot";
    public static final String ACC_SHORT = "com.jamworks.dynamicspot/.OverlayServiceSpot";
    public static final String KEEP_ALIVE_CHANNEL_ID = "dynamicspot_root_keepalive";
    public static final String ACTION_KEEPALIVE_TICK = "com.jamworks.dynamicspot.ACTION_ROOT_KEEPALIVE_TICK";
    public static final String PREF_ROOT_GRANTED = "root_granted_once";

    static final ExecutorService ROOT_EXEC = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static volatile boolean sRootGranted = false;
    private static volatile boolean sToastShown = false;
    private static volatile long sLastReviveMs = 0L;

    private RootManager() {
    }

    public static boolean isAlwaysOnEnabled(Context ctx) {
        if (ctx == null) {
            return true;
        }
        return PreferenceManager.getDefaultSharedPreferences(ctx.getApplicationContext()).getBoolean("prefAlwaysOn", true);
    }

    public static boolean isKeepAliveNotification(StatusBarNotification sbn) {
        if (sbn == null || sbn.getNotification() == null) {
            return false;
        }
        return KEEP_ALIVE_CHANNEL_ID.equals(sbn.getNotification().getChannelId());
    }

    private static boolean hasRootFlag(Context ctx) {
        if (sRootGranted) {
            return true;
        }
        if (ctx == null) {
            return false;
        }
        return PreferenceManager.getDefaultSharedPreferences(ctx.getApplicationContext()).getBoolean(PREF_ROOT_GRANTED, false);
    }

    private static void markRootGranted(Context ctx, boolean granted) {
        sRootGranted = granted;
        if (granted && ctx != null) {
            PreferenceManager.getDefaultSharedPreferences(ctx.getApplicationContext())
                    .edit()
                    .putBoolean(PREF_ROOT_GRANTED, true)
                    .apply();
        }
    }

    public static synchronized boolean requestRootSync(Context ctx) {
        java.lang.Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            final InputStream in = p.getInputStream();
            final ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
            Thread drainer = new Thread(new Runnable() {
                @Override
                public void run() {
                    byte[] buf = new byte[1024];
                    try {
                        int n;
                        while ((n = in.read(buf)) != -1) {
                            outBuf.write(buf, 0, n);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
            drainer.setDaemon(true);
            drainer.start();

            boolean finished = p.waitFor(30L, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                markRootGranted(ctx, false);
                return false;
            }
            try {
                drainer.join(1000L);
            } catch (InterruptedException ignored) {
            }
            String output = new String(outBuf.toByteArray(), "UTF-8");
            boolean ok = p.exitValue() == 0 && output.contains("uid=0");
            markRootGranted(ctx, ok);
            return ok;
        } catch (Throwable t) {
            sRootGranted = false;
            return false;
        } finally {
            if (p != null) {
                try {
                    p.getInputStream().close();
                } catch (Throwable ignored) {
                }
                try {
                    p.getOutputStream().close();
                } catch (Throwable ignored) {
                }
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public static synchronized boolean runRootScript(String script) {
        java.lang.Process p = null;
        try {
            p = new ProcessBuilder("su").redirectErrorStream(true).start();
            final InputStream in = p.getInputStream();
            Thread drainer = new Thread(new Runnable() {
                @Override
                public void run() {
                    byte[] buf = new byte[1024];
                    try {
                        while (in.read(buf) != -1) {
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
            drainer.setDaemon(true);
            drainer.start();

            OutputStream os = p.getOutputStream();
            os.write((script + "\nexit\n").getBytes("UTF-8"));
            os.flush();
            os.close();

            boolean finished = p.waitFor(20L, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                sRootGranted = false;
                return false;
            }
            try {
                drainer.join(1000L);
            } catch (InterruptedException ignored) {
            }
            boolean ok = p.exitValue() == 0;
            if (!ok) {
                sRootGranted = false;
            }
            return ok;
        } catch (Throwable t) {
            sRootGranted = false;
            return false;
        } finally {
            if (p != null) {
                try {
                    p.getInputStream().close();
                } catch (Throwable ignored) {
                }
                try {
                    p.getOutputStream().close();
                } catch (Throwable ignored) {
                }
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String buildGrantScript(int pid, boolean enableAcc, boolean forceRebindAcc, boolean includeHeavyPerms) {
        StringBuilder sb = new StringBuilder();
        sb.append("PKG='").append(PKG).append("'\n");
        sb.append("NOTIF='").append(NOTIF_COMPONENT).append("'\n");
        sb.append("ACC='").append(ACC_COMPONENT).append("'\n");
        sb.append("ACC_SHORT='").append(ACC_SHORT).append("'\n");
        sb.append("echo -900 > /proc/").append(pid).append("/oom_score_adj 2>/dev/null || true\n");

        sb.append("cmd notification allow_listener \"$NOTIF\" 2>/dev/null || true\n");
        sb.append("CUR_NL=$(settings get secure enabled_notification_listeners 2>/dev/null | tr -d '\\r\\n')\n");
        sb.append("case \":$CUR_NL:\" in\n");
        sb.append("  *\":$NOTIF:\"*) ;;\n");
        sb.append("  *)\n");
        sb.append("    if [ -z \"$CUR_NL\" ] || [ \"$CUR_NL\" = \"null\" ]; then\n");
        sb.append("      settings put secure enabled_notification_listeners \"$NOTIF\" 2>/dev/null || true\n");
        sb.append("    else\n");
        sb.append("      settings put secure enabled_notification_listeners \"$CUR_NL:$NOTIF\" 2>/dev/null || true\n");
        sb.append("    fi\n");
        sb.append("    ;;\n");
        sb.append("esac\n");

        if (enableAcc) {
            sb.append("CUR_ACC=$(settings get secure enabled_accessibility_services 2>/dev/null | tr -d '\\r\\n')\n");
            sb.append("WITHOUT=\"\"\n");
            sb.append("HAS_ACC=0\n");
            sb.append("OLD_IFS=\"$IFS\"\n");
            sb.append("IFS=\":\"\n");
            sb.append("for item in $CUR_ACC; do\n");
            sb.append("  case \"$item\" in\n");
            sb.append("    \"\"|\"null\") ;;\n");
            sb.append("    \"$ACC\"|\"$ACC_SHORT\") HAS_ACC=1 ;;\n");
            sb.append("    *)\n");
            sb.append("      if [ -z \"$WITHOUT\" ]; then\n");
            sb.append("        WITHOUT=\"$item\"\n");
            sb.append("      else\n");
            sb.append("        WITHOUT=\"$WITHOUT:$item\"\n");
            sb.append("      fi\n");
            sb.append("      ;;\n");
            sb.append("  esac\n");
            sb.append("done\n");
            sb.append("IFS=\"$OLD_IFS\"\n");

            sb.append("if [ \"$HAS_ACC\" -eq 0 ]; then\n");
            sb.append("  if [ -z \"$WITHOUT\" ]; then\n");
            sb.append("    settings put secure enabled_accessibility_services \"$ACC\" 2>/dev/null || true\n");
            sb.append("  else\n");
            sb.append("    settings put secure enabled_accessibility_services \"$WITHOUT:$ACC\" 2>/dev/null || true\n");
            sb.append("  fi\n");
            sb.append("  settings put secure accessibility_enabled 1 2>/dev/null || true\n");
            if (forceRebindAcc) {
                sb.append("else\n");
                sb.append("  if [ -z \"$WITHOUT\" ]; then\n");
                sb.append("    settings put secure enabled_accessibility_services \"\" 2>/dev/null || true\n");
                sb.append("    sleep 1\n");
                sb.append("    settings put secure enabled_accessibility_services \"$ACC\" 2>/dev/null || true\n");
                sb.append("  else\n");
                sb.append("    settings put secure enabled_accessibility_services \"$WITHOUT\" 2>/dev/null || true\n");
                sb.append("    sleep 1\n");
                sb.append("    settings put secure enabled_accessibility_services \"$WITHOUT:$ACC\" 2>/dev/null || true\n");
                sb.append("  fi\n");
                sb.append("  settings put secure accessibility_enabled 1 2>/dev/null || true\n");
            } else {
                sb.append("else\n");
                sb.append("  settings put secure accessibility_enabled 1 2>/dev/null || true\n");
            }
            sb.append("fi\n");
        }

        if (includeHeavyPerms) {
            sb.append("dumpsys deviceidle whitelist +\"$PKG\" 2>/dev/null || true\n");
            sb.append("cmd deviceidle whitelist +\"$PKG\" 2>/dev/null || true\n");
            sb.append("am set-standby-bucket \"$PKG\" active 2>/dev/null || true\n");
            sb.append("for op in RUN_IN_BACKGROUND RUN_ANY_IN_BACKGROUND WAKE_LOCK START_FOREGROUND SYSTEM_ALERT_WINDOW WRITE_SETTINGS GET_USAGE_STATS MANAGE_EXTERNAL_STORAGE RECEIVE_SENSITIVE_NOTIFICATIONS; do\n");
            sb.append("  appops set \"$PKG\" \"$op\" allow 2>/dev/null || true\n");
            sb.append("done\n");
            sb.append("for perm in android.permission.WRITE_SECURE_SETTINGS android.permission.RECORD_AUDIO android.permission.READ_CONTACTS android.permission.CAMERA android.permission.READ_EXTERNAL_STORAGE android.permission.WRITE_EXTERNAL_STORAGE android.permission.POST_NOTIFICATIONS android.permission.BLUETOOTH_CONNECT; do\n");
            sb.append("  pm grant \"$PKG\" \"$perm\" 2>/dev/null || true\n");
            sb.append("done\n");
        }
        sb.append("true\n");
        return sb.toString();
    }

    private static synchronized boolean grantAllSync(Context ctx, boolean enableAcc, boolean forceRebindAcc, boolean includeHeavy) {
        Context appCtx = ctx.getApplicationContext();
        if (!sRootGranted && !requestRootSync(appCtx)) {
            return false;
        }
        String script = buildGrantScript(Process.myPid(), enableAcc, forceRebindAcc, includeHeavy);
        boolean ok = runRootScript(script);
        if (!ok) {
            if (!requestRootSync(appCtx)) {
                return false;
            }
            ok = runRootScript(script);
        }
        if (ok) {
            PreferenceManager.getDefaultSharedPreferences(appCtx)
                    .edit()
                    .putBoolean("prefAskDisableOptimize4", true)
                    .apply();
            if (enableAcc) {
                RootKeepAliveService.start(appCtx);
            }
        }
        return ok;
    }

    private static void waitForServices(Context ctx, boolean waitNotif, boolean waitAcc, int maxMs) {
        long deadline = System.currentTimeMillis() + maxMs;
        while (System.currentTimeMillis() < deadline) {
            boolean notifOk = !waitNotif || a.x(ctx);
            boolean accOk = !waitAcc || a.A(ctx);
            if (notifOk && accOk) {
                return;
            }
            try {
                Thread.sleep(250L);
            } catch (InterruptedException ignored) {
                return;
            }
        }
    }

    private static void refreshActivityUi(final Activity activity) {
        if (activity == null) {
            return;
        }
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                if (activity instanceof Tutorial) {
                    ((Tutorial) activity).s();
                } else if (activity instanceof SettingsHome) {
                    SettingsHome sh = (SettingsHome) activity;
                    sh.V();
                    sh.U();
                }
            }
        });
    }

    private static void showToast(final Context ctx, final String msg) {
        if (ctx == null) {
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                try {
                    Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    public static void onAppCreate(Context ctx) {
        if (ctx == null) {
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        if (!isAlwaysOnEnabled(appCtx)) {
            return;
        }
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(appCtx);
        if (prefs.getBoolean(PREF_ROOT_GRANTED, false) || prefs.getBoolean("tut_4", false)) {
            ROOT_EXEC.execute(new Runnable() {
                @Override
                public void run() {
                    performKeepAliveTick(appCtx, true);
                }
            });
        }
    }

    public static void initRootAndGrantAllAsync(final Activity activity, final boolean showToastFlag) {
        if (activity == null) {
            return;
        }
        final Context appCtx = activity.getApplicationContext();
        ROOT_EXEC.execute(new Runnable() {
            @Override
            public void run() {
                boolean hasRoot = requestRootSync(appCtx);
                if (hasRoot) {
                    boolean wantAcc = (activity instanceof Tutorial) || isAlwaysOnEnabled(appCtx);
                    boolean rebindAcc = wantAcc && !a.A(appCtx);
                    grantAllSync(appCtx, wantAcc, rebindAcc, true);
                    waitForServices(appCtx, true, wantAcc, 2000);
                    refreshActivityUi(activity);
                    if (showToastFlag && !sToastShown) {
                        sToastShown = true;
                        showToast(appCtx, "Root\u6743\u9650\u5df2\u83b7\u53d6\uff0c\u5df2\u81ea\u52a8\u6388\u4e88\u6743\u9650\u5e76\u5f00\u542f\u4fdd\u6d3b");
                    }
                } else if (showToastFlag && !sToastShown) {
                    sToastShown = true;
                    showToast(appCtx, "\u672a\u83b7\u53d6Root\u6743\u9650\uff0c\u5c06\u4f7f\u7528\u624b\u52a8\u6388\u6743");
                }
            }
        });
    }

    public static void handleNotificationAccessClick(final Activity activity, final int reqCode) {
        if (activity == null) {
            return;
        }
        final Context appCtx = activity.getApplicationContext();
        ROOT_EXEC.execute(new Runnable() {
            @Override
            public void run() {
                boolean wantAcc = isAlwaysOnEnabled(appCtx);
                boolean ok = grantAllSync(appCtx, wantAcc, false, true);
                if (ok) {
                    waitForServices(appCtx, true, false, 1500);
                    if (a.x(appCtx)) {
                        refreshActivityUi(activity);
                        showToast(appCtx, "\u5df2\u901a\u8fc7Root\u76f4\u63a5\u6388\u4e88\u901a\u77e5\u8bfb\u53d6\u6743\u9650");
                        return;
                    }
                }
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!activity.isFinishing() && !activity.isDestroyed()) {
                            a.aOrig(activity, reqCode);
                        }
                    }
                });
            }
        });
    }

    public static void handleAccessibilityClick(final Activity activity, final int reqCode) {
        if (activity == null) {
            return;
        }
        final Context appCtx = activity.getApplicationContext();
        ROOT_EXEC.execute(new Runnable() {
            @Override
            public void run() {
                boolean ok = grantAllSync(appCtx, true, !a.A(appCtx), true);
                if (ok) {
                    waitForServices(appCtx, false, true, 2500);
                    if (a.A(appCtx)) {
                        refreshActivityUi(activity);
                        showToast(appCtx, "\u5df2\u901a\u8fc7Root\u76f4\u63a5\u5f00\u542f\u65e0\u969c\u788d\u4e0e\u4fdd\u6d3b\u6743\u9650");
                        return;
                    }
                }
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!activity.isFinishing() && !activity.isDestroyed()) {
                            a.bOrig(activity, reqCode);
                        }
                    }
                });
            }
        });
    }

    public static void handleBatteryOptimizationClick(final Activity activity, final int reqCode) {
        if (activity == null) {
            return;
        }
        final Context appCtx = activity.getApplicationContext();
        ROOT_EXEC.execute(new Runnable() {
            @Override
            public void run() {
                boolean ok = grantAllSync(appCtx, isAlwaysOnEnabled(appCtx), false, true);
                if (ok) {
                    showToast(appCtx, "\u5df2\u901a\u8fc7Root\u914d\u7f6e\u540e\u53f0\u767d\u540d\u5355\u4e0e\u4fdd\u6d3b");
                    return;
                }
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!activity.isFinishing() && !activity.isDestroyed()) {
                            try {
                                Intent intent = new Intent("android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
                                        Uri.parse("package:" + activity.getPackageName()));
                                activity.startActivityForResult(intent, reqCode);
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                });
            }
        });
    }

    public static void handleSettingsHomeSwitchOn(final SettingsHome activity) {
        if (activity == null) {
            return;
        }
        final Context appCtx = activity.getApplicationContext();
        ROOT_EXEC.execute(new Runnable() {
            @Override
            public void run() {
                boolean ok = grantAllSync(appCtx, true, !a.A(appCtx), true);
                if (ok) {
                    waitForServices(appCtx, true, true, 2500);
                    if (a.x(appCtx) && a.A(appCtx)) {
                        refreshActivityUi(activity);
                        showToast(appCtx, "\u5df2\u901a\u8fc7Root\u81ea\u52a8\u542f\u7528\u5168\u90e8\u6743\u9650\u5e76\u5f00\u542f\u4fdd\u6d3b");
                        return;
                    }
                }
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (activity.isFinishing() || activity.isDestroyed()) {
                            return;
                        }
                        if (!a.x(appCtx)) {
                            a.aOrig(activity, 101);
                        } else if (!a.A(appCtx)) {
                            a.bOrig(activity, 300);
                        }
                    }
                });
            }
        });
    }

    public static void handleSettingsHomeReviveDialog(final SettingsHome activity) {
        if (activity == null) {
            return;
        }
        final Context appCtx = activity.getApplicationContext();
        ROOT_EXEC.execute(new Runnable() {
            @Override
            public void run() {
                boolean ok = grantAllSync(appCtx, true, !a.A(appCtx), true);
                if (ok) {
                    waitForServices(appCtx, false, true, 2000);
                    if (a.A(appCtx)) {
                        refreshActivityUi(activity);
                        return;
                    }
                }
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!activity.isFinishing() && !activity.isDestroyed()) {
                            activity.R_orig();
                        }
                    }
                });
            }
        });
    }

    public static void applyProcessKeepAliveAsync(Context ctx) {
        if (ctx == null) {
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        if (!isAlwaysOnEnabled(appCtx) || !hasRootFlag(appCtx)) {
            return;
        }
        ROOT_EXEC.execute(new Runnable() {
            @Override
            public void run() {
                if (!isAlwaysOnEnabled(appCtx)) {
                    return;
                }
                if (runRootScript("echo -900 > /proc/" + Process.myPid() + "/oom_score_adj 2>/dev/null || true\ntrue\n")) {
                    markRootGranted(appCtx, true);
                    RootKeepAliveService.start(appCtx);
                }
            }
        });
    }

    public static void performKeepAliveTickAsync(Context ctx, final boolean includeHeavy) {
        if (ctx == null) {
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        ROOT_EXEC.execute(new Runnable() {
            @Override
            public void run() {
                performKeepAliveTick(appCtx, includeHeavy);
            }
        });
    }

    public static void performKeepAliveTick(Context ctx, boolean includeHeavy) {
        if (ctx == null) {
            return;
        }
        Context appCtx = ctx.getApplicationContext();
        if (!isAlwaysOnEnabled(appCtx)) {
            RootKeepAliveService.stop(appCtx);
            return;
        }
        if (!hasRootFlag(appCtx)) {
            return;
        }
        boolean notifMissing = !a.x(appCtx);
        boolean accMissing = !a.A(appCtx);
        if (notifMissing || accMissing || includeHeavy) {
            grantAllSync(appCtx, true, accMissing, true);
        } else {
            runRootScript("echo -900 > /proc/" + Process.myPid() + "/oom_score_adj 2>/dev/null || true\ntrue\n");
        }
    }

    public static void onServiceDisconnectedOrDestroyed(Context ctx) {
        if (ctx == null) {
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        if (!isAlwaysOnEnabled(appCtx)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - sLastReviveMs < 5000L) {
            return;
        }
        sLastReviveMs = now;
        RootKeepAliveService.scheduleAlarm(appCtx, 3000L);
        if (!hasRootFlag(appCtx)) {
            return;
        }
        ROOT_EXEC.execute(new Runnable() {
            @Override
            public void run() {
                performKeepAliveTick(appCtx, true);
            }
        });
    }
}
