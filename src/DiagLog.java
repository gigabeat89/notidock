package local.droplet.poc;

import android.content.Context;
import android.os.Build;
import android.provider.Settings;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/** A bounded, in-memory log of NotiDock events. Callers supply event names only. */
final class DiagLog {
    private static final int MAX_ENTRIES = 120;
    private static final ArrayDeque<String> events = new ArrayDeque<>(MAX_ENTRIES);
    private static final SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

    private DiagLog() { }

    static synchronized void record(String event) {
        if (events.size() == MAX_ENTRIES) events.removeFirst();
        events.addLast(time.format(new Date()) + " " + event);
    }

    static String buildReport(Context context) {
        StringBuilder report = new StringBuilder("NotiDock Diagnostics\n");
        report.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append("\nAndroid: ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n\nPermissions\n")
                .append("Accessibility: ").append(MainActivity.serviceEnabled(context,
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, StatusBarGestureService.class))
                .append("\nNotification access: ").append(MainActivity.serviceEnabled(context,
                        "enabled_notification_listeners", NowPlaying.class))
                .append("\nDisplay over other apps: ").append(Settings.canDrawOverlays(context))
                .append("\nBattery optimization exempt: ").append(MainActivity.batteryUnrestricted(context))
                .append("\nShizuku access: ").append(HuaweiPencilMenu.hasPermission())
                .append("\n\nSettings\n")
                .append("Dock style: ").append(MainActivity.selectedStyle(context))
                .append("\nApp notifications: ").append(MainActivity.appBannersEnabled(context))
                .append("\nTrack alerts: ").append(MainActivity.trackChangeNotifications(context))
                .append("\nM-Pencil card: ").append(PencilWatchService.isEnabled(context))
                .append("\nHuawei charging popup: ").append(HuaweiPencilMenu.enabled(context))
                .append("\nShow both charging alerts: ").append(PencilWatchService.showsAfterHuawei(context))
                .append("\nAutoWiFi+ Wi-Fi Direct: ").append(WifiDirectStatus.current(context) != null)
                .append("\n\nRecent NotiDock events\n");
        synchronized (DiagLog.class) {
            if (events.isEmpty()) report.append("(no events in this session)\n");
            for (String entry : events) report.append(entry).append('\n');
        }
        return report.toString();
    }
}
