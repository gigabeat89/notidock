package local.droplet.poc;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.os.IBinder;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

import local.droplet.island.IslandNotification;

public final class PencilWatchService extends Service {
    private static final String CHANNEL = "pencil_watch";
    private static final int NOTIFICATION_ID = 1;
    private static boolean watching;
    private PencilMonitor monitor;

    static boolean isWatching() {
        return watching;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        monitor = new PencilMonitor(getContentResolver(), getSystemService(PowerManager.class),
                this::showPencilCharge, StatusBarGestureService::pencilDetached);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(NOTIFICATION_ID, statusNotification());
        watching = Settings.canDrawOverlays(this);
        if (!watching) {
            stopSelf();
            return START_NOT_STICKY;
        }
        monitor.start();
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        monitor.stop();
        watching = false;
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    private Notification statusNotification() {
        NotificationChannel channel = new NotificationChannel(
                CHANNEL, "M-Pencil watch", NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent tap = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_pencil_monitor)
                .setContentTitle("Droplet · Watching M-Pencil")
                .setContentText("Tap to manage the charging card")
                .setContentIntent(tap)
                .setOngoing(true)
                .build();
    }

    private void showPencilCharge(int batteryLevel) {
        if (StatusBarGestureService.showPencil(batteryLevel)) {
            return;
        }
        boolean hasBatteryLevel = batteryLevel >= 0 && batteryLevel <= 100;
        String message = hasBatteryLevel
                ? "Charging  ·  " + batteryLevel + "%" : "Attached to the tablet";
        Drawable bolt = null;
        if (hasBatteryLevel) {
            bolt = getDrawable(R.drawable.ic_pencil_monitor).mutate();
            bolt.setTint(0xff54df91);
        }
        boolean shown = IslandNotification.showStatusOverlay(this, getDrawable(R.drawable.pen_widget_tip),
                "M-Pencil", message, bolt, MainActivity.selectedStyle(this));
        Log.i("DropletPencil", "Overlay shown=" + shown);
    }
}
