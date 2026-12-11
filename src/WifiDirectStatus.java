package local.droplet.poc;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;

final class WifiDirectStatus {
    static final String PACKAGE = "community.nearlink";
    private static final String CHANGED = "community.nearlink.action.WIFI_DIRECT_STATUS_CHANGED";
    private static final String PUBLISH_PERMISSION = "community.nearlink.permission.PUBLISH_WIFI_DIRECT_STATUS";
    private static final Uri URI = Uri.parse("content://community.nearlink.wifi_direct_status");

    static void registerChanges(Context context, BroadcastReceiver receiver, Handler handler) {
        IntentFilter filter = new IntentFilter(CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, PUBLISH_PERMISSION, handler, Context.RECEIVER_EXPORTED);
        } else {
            context.registerReceiver(receiver, filter, PUBLISH_PERMISSION, handler);
        }
    }

    static NotchEntry current(Context context) {
        Bundle status;
        try {
            status = context.getContentResolver().call(URI, "status", null, null);
        } catch (IllegalArgumentException | SecurityException unavailable) {
            return null;
        }
        String message = status == null ? null : status.getString("connected_text");
        if (message == null) return null;

        Drawable icon;
        try {
            icon = context.getPackageManager().getApplicationIcon(PACKAGE);
        } catch (PackageManager.NameNotFoundException unavailable) {
            icon = null;
        }
        return new NotchEntry(PACKAGE, icon, "AutoWiFi+", message, null);
    }
}
