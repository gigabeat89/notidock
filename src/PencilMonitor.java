package local.droplet.poc;

import android.content.ContentResolver;
import android.database.Cursor;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

final class PencilMonitor {
    private static final String ATTACHED = "pencil_hall_attach_state";
    private static final String LEVEL = "huawei_bt_pencil_battery_level";
    private static final long ACTIVE_CHECK_MS = 400L;
    private static final long SCREEN_OFF_CHECK_MS = 1500L;

    interface OnAttach {
        void show(int batteryLevel);
    }

    private final ContentResolver resolver;
    private final PowerManager power;
    private final OnAttach onAttach;
    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread readerThread;

    PencilMonitor(ContentResolver resolver, PowerManager power, OnAttach onAttach) {
        this.resolver = resolver;
        this.power = power;
        this.onAttach = onAttach;
    }

    void start() {
        if (readerThread != null) {
            return;
        }
        HandlerThread reader = new HandlerThread("Droplet pencil reader");
        readerThread = reader;
        reader.start();
        Handler worker = new Handler(reader.getLooper());
        worker.post(new Runnable() {
            private boolean attached;

            @Override
            public void run() {
                if (!power.isInteractive()) {
                    worker.postDelayed(this, SCREEN_OFF_CHECK_MS);
                    return;
                }
                String state = readAttachment(resolver);
                if (state != null && attached != "true".equals(state)) {
                    attached = "true".equals(state);
                    if (attached) {
                        int batteryLevel = readBatteryLevel(resolver);
                        Log.i("DropletPencil", "Attached, battery=" + batteryLevel);
                        main.post(() -> {
                            if (readerThread == reader) {
                                onAttach.show(batteryLevel);
                            }
                        });
                    } else {
                        Log.i("DropletPencil", "Detached");
                    }
                }
                worker.postDelayed(this, ACTIVE_CHECK_MS);
            }
        });
    }

    static boolean supportsAttachment(ContentResolver resolver) {
        return readAttachment(resolver) != null;
    }

    static boolean isAttached(ContentResolver resolver) {
        return "true".equals(readAttachment(resolver));
    }

    void stop() {
        if (readerThread != null) {
            readerThread.quitSafely();
            readerThread = null;
        }
        main.removeCallbacksAndMessages(null);
    }

    private static String readAttachment(ContentResolver resolver) {
        // Read the provider directly when Huawei does not deliver change notifications on Home.
        try (Cursor row = resolver.query(Settings.Global.getUriFor(ATTACHED),
                new String[]{"value"}, null, null, null)) {
            if (row != null && row.moveToFirst()) {
                String state = row.getString(0);
                if ("true".equals(state) || "false".equals(state)) {
                    return state;
                }
            }
        } catch (SecurityException ignored) {
            // Some builds only expose named reads through Settings.Global.
        }
        try {
            String state = Settings.Global.getString(resolver, ATTACHED);
            return "true".equals(state) || "false".equals(state) ? state : null;
        } catch (SecurityException ignored) {
            return null;
        }
    }

    static int readBatteryLevel(ContentResolver resolver) {
        try {
            return Settings.Global.getInt(resolver, LEVEL, -1);
        } catch (SecurityException ignored) {
            return -1;
        }
    }
}
