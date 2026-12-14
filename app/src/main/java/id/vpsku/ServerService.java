package id.vpsku;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/** Foreground service penjaga server/bot. Tipe specialUse + izin FOREGROUND_SERVICE_SPECIAL_USE. */
public class ServerService extends Service {
    public static final String ACTION_STOP_ALL = "id.vpsku.STOP_ALL";
    private static final int NOTIF_ID = 41;
    private static final String CHANNEL = "vpsku_server";
    private PowerManager.WakeLock wakeLock;

    public static void refresh(Context ctx) {
        if (ctx == null) return;
        Intent i = new Intent(ctx, ServerService.class);
        try {
            if (Engine.anyRunning()) {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
                else ctx.startService(i);
            } else {
                ctx.stopService(i);
            }
        } catch (Throwable t) {
            Engine.log("sistem", "Foreground service gagal: " + t.getMessage());
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Server VPSKu", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Status server Debian lokal dan bot WhatsApp");
            nm.createNotificationChannel(ch);
        }
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vpsku:server");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire(6L * 60 * 60 * 1000); // timeout 6 jam, tidak selamanya
        } catch (Throwable ignored) {}
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP_ALL.equals(intent.getAction())) {
            Engine.stopAllServices();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            Notification n = buildNotification();
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Throwable t) {
            Engine.log("sistem", "startForeground gagal: " + t.getMessage());
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!Engine.anyRunning()) { stopForeground(true); stopSelf(); }
        return START_STICKY;
    }

    private Notification buildNotification() {
        StringBuilder sb = new StringBuilder();
        for (String s : Engine.SERVICES) {
            if (Engine.serviceRunning(s)) {
                if (sb.length() > 0) sb.append("  •  ");
                sb.append(Engine.serviceLabel(s)).append(" jalan");
            }
        }
        if (sb.length() == 0) sb.append("Server berhenti");
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, ServerService.class).setAction(ACTION_STOP_ALL);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return b.setContentTitle("VPSKu")
                .setContentText(sb.toString())
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentIntent(openPi)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Stop semua", stopPi).build())
                .build();
    }

    @Override public void onDestroy() {
        try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
