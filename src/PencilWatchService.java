package local.droplet.poc;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import local.droplet.island.IslandNotification;

public final class PencilWatchService extends Service {
    private static final String CHANNEL = "pencil_watch";
    private static final int NOTIFICATION_ID = 1;
    // The popup lasts about 2 s and can start over 600 ms after the dock signal.
    private static final long HUAWEI_CHARGING_POPUP_MS = 2800L;
    private static boolean watching;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable finishHuaweiPopup = () -> StatusBarGestureService.yieldToPencilPopup(false);
    private PencilMonitor monitor;
    private boolean screenReceiverRegistered;
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (monitor == null) {
                return;
            }
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                monitor.onScreenStateChanged(false);
            } else if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                monitor.onScreenStateChanged(true);
            }
        }
    };

    private static boolean shouldWatch(Context context) {
        return HuaweiPencilMenu.enabled(context) != null
                && PencilMonitor.supportsAttachment(context.getContentResolver());
    }

    static void syncMonitoring(Context context) {
        boolean needed = shouldWatch(context);
        if (needed == watching) {
            return;
        }
        Intent service = new Intent(context, PencilWatchService.class);
        if (!needed) {
            context.stopService(service);
            return;
        }
        try {
            context.startForegroundService(service);
        } catch (IllegalStateException | SecurityException unavailable) {
            Log.w("DropletPencil", "Could not resume watching M-Pencil", unavailable);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        monitor = new PencilMonitor(getContentResolver(), getSystemService(PowerManager.class),
                this::onDockHint, this::onPencilAttached, this::onPencilDetached);
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(screenReceiver, filter);
        }
        screenReceiverRegistered = true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(NOTIFICATION_ID, statusNotification());
        watching = shouldWatch(this);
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
        if (screenReceiverRegistered) {
            unregisterReceiver(screenReceiver);
            screenReceiverRegistered = false;
        }
        monitor.stop();
        main.removeCallbacks(finishHuaweiPopup);
        StatusBarGestureService.yieldToPencilPopup(false);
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
                .setContentTitle(getString(R.string.pencil_watch_notification))
                .setContentText("Tap to manage the charging card")
                .setContentIntent(tap)
                .setOngoing(true)
                .build();
    }

    private void onDockHint() {
        if (Boolean.TRUE.equals(HuaweiPencilMenu.enabled(this))) {
            reserveHuaweiPopupTime();
        }
    }

    private void reserveHuaweiPopupTime() {
        StatusBarGestureService.yieldToPencilPopup(true);
        main.removeCallbacks(finishHuaweiPopup);
        main.postDelayed(finishHuaweiPopup, HUAWEI_CHARGING_POPUP_MS);
    }

    private void onPencilAttached(int batteryLevel) {
        Boolean huaweiPopupEnabled = HuaweiPencilMenu.enabled(this);
        if (Boolean.TRUE.equals(huaweiPopupEnabled)) {
            reserveHuaweiPopupTime();
        } else if (Boolean.FALSE.equals(huaweiPopupEnabled)) {
            main.removeCallbacks(finishHuaweiPopup);
            StatusBarGestureService.yieldToPencilPopup(false);
            showPencilCharge(batteryLevel);
        }
    }

    private void onPencilDetached() {
        StatusBarGestureService.pencilDetached();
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
        DiagLog.record(shown ? "M-Pencil card shown" : "M-Pencil card skipped");
    }
}
