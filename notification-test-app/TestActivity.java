package local.droplet.notificationtest;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class TestActivity extends Activity {
    private TextView status;
    private int requestedDelay;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(
                TestNotificationReceiver.CHANNEL, "Test banners", NotificationManager.IMPORTANCE_HIGH));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(24 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);
        TextView heading = new TextView(this);
        heading.setText("NotiDock Test");
        heading.setTextSize(26);
        content.addView(heading);
        addButton(content, "Send test notification", () -> send(0));
        addButton(content, "Send in 5 seconds", () -> send(5000));
        addButton(content, "Clear test notifications", () -> {
            getSystemService(AlarmManager.class).cancel(delayedNotification());
            notifications.cancelAll();
            status.setText("Test notifications cleared.");
        });
        status = new TextView(this);
        if (TestNotificationReceiver.TEST_DESTINATION.equals(getIntent().getData())) {
            status.setText("Opened the notification deep link.");
        }
        content.addView(status);
        setContentView(content);
    }

    private void addButton(LinearLayout content, String text, Runnable action) {
        Button button = new Button(this);
        button.setText(text);
        button.setOnClickListener(view -> action.run());
        content.addView(button);
    }

    private void send(int delay) {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestedDelay = delay;
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 1);
            return;
        }
        if (delay == 0) {
            TestNotificationReceiver.post(this);
            status.setText("Test notification sent.");
            return;
        }
        AlarmManager alarms = getSystemService(AlarmManager.class);
        long triggerAt = SystemClock.elapsedRealtime() + delay;
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
            alarms.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, delayedNotification());
            status.setText("Sending in 5 seconds. You can go to Home now.");
        } else {
            alarms.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, delayedNotification());
            status.setText("Scheduled. Android may delay delivery without exact alarm access.");
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == 1 && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            send(requestedDelay);
        }
    }

    private PendingIntent delayedNotification() {
        return PendingIntent.getBroadcast(this, 0, new Intent(this, TestNotificationReceiver.class),
                PendingIntent.FLAG_IMMUTABLE);
    }
}
