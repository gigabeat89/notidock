package local.droplet.notificationtest;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;

public final class TestNotificationReceiver extends BroadcastReceiver {
    static final String CHANNEL = "test_banner";
    static final Uri TEST_DESTINATION = Uri.parse("notidock-test://notification/details");

    @Override public void onReceive(Context context, Intent intent) {
        post(context);
    }

    static void post(Context context) {
        PendingIntent open = PendingIntent.getActivity(context, 0,
                new Intent(Intent.ACTION_VIEW, TEST_DESTINATION, context, TestActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Test notification")
                .setContentText("This message should stay in Notification Center.")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build();
        context.getSystemService(NotificationManager.class)
                .notify((int) SystemClock.elapsedRealtime(), notification);
    }
}
