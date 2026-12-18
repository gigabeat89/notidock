package local.droplet.poc;

import android.content.ContentResolver;
import android.database.ContentObserver;
import android.database.Cursor;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

final class PencilMonitor {
    private static final String ATTACHED = "pencil_hall_attach_state";
    private static final String AUX_STATE = "huawei_bt_pencil_aux_state";
    private static final String LEVEL = "huawei_bt_pencil_battery_level";
    private static final long ACTIVE_CHECK_MS = 2000L;
    private static final long HALL_CONFIRM_MS = 150L;
    private static final long COIL_CONFIRM_MS = 65L;

    interface OnAttach {
        void show(int batteryLevel);
    }

    private final ContentResolver resolver;
    private final PowerManager power;
    private final Runnable onDockHint;
    private final OnAttach onAttach;
    private final Runnable onDetach;
    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread readerThread;
    private Handler workerHandler;
    private AttachmentReader activePoll;
    private ContentObserver observer;

    PencilMonitor(ContentResolver resolver, PowerManager power, Runnable onDockHint,
            OnAttach onAttach, Runnable onDetach) {
        this.resolver = resolver;
        this.power = power;
        this.onDockHint = onDockHint;
        this.onAttach = onAttach;
        this.onDetach = onDetach;
    }

    void start() {
        if (readerThread != null) {
            return;
        }
        HandlerThread reader = new HandlerThread("Droplet pencil reader");
        readerThread = reader;
        reader.start();
        Handler worker = new Handler(reader.getLooper());
        workerHandler = worker;
        AttachmentReader poll = new AttachmentReader(reader, worker);
        activePoll = poll;
        ContentObserver changes = new ContentObserver(worker) {
            @Override public void onChange(boolean selfChange) {
                poll.read();
            }
        };
        try {
            resolver.registerContentObserver(Settings.Global.getUriFor(ATTACHED), false, changes);
            observer = changes;
            resolver.registerContentObserver(Settings.Global.getUriFor(AUX_STATE), false, changes);
        } catch (SecurityException unavailable) {
            // Continue polling on Huawei builds that restrict settings observers.
        }
        worker.post(poll);
    }

    void onScreenStateChanged(boolean interactive) {
        Handler worker = workerHandler;
        AttachmentReader poll = activePoll;
        if (worker == null || poll == null) {
            return;
        }
        worker.removeCallbacks(poll);
        if (interactive) {
            worker.post(poll);
        }
    }

    private final class AttachmentReader implements Runnable {
        private final HandlerThread reader;
        private final Handler worker;
        private final Runnable confirmAttachment = this::confirm;
        private boolean confirming;
        private boolean sentDockHint;
        private boolean attached;
        private boolean pendingDisplay;

        AttachmentReader(HandlerThread reader, Handler worker) {
            this.reader = reader;
            this.worker = worker;
        }

        @Override public void run() {
            read();
            if (power.isInteractive()) {
                worker.postDelayed(this, ACTIVE_CHECK_MS);
            }
        }

        void read() {
            String state = readDockState(readAttachment(resolver));
            boolean coilDetected = "ping".equals(state) || "connected".equals(state);
            if ("false".equals(state)) {
                sentDockHint = false;
                if (confirming) {
                    confirming = false;
                    worker.removeCallbacks(confirmAttachment);
                }
                if (attached) {
                    attached = false;
                    pendingDisplay = false;
                    Log.i("DropletPencil", "Detached");
                    DiagLog.record("M-Pencil detached");
                    deliver(onDetach);
                }
            } else if (coilDetected || "true".equals(state)) {
                if (!attached && !confirming) {
                    confirming = true;
                    worker.postDelayed(confirmAttachment, coilDetected ? COIL_CONFIRM_MS : HALL_CONFIRM_MS);
                }
                if (!attached && coilDetected && !sentDockHint && power.isInteractive()) {
                    // A charging error after removal can set the hall flag without a coil handshake.
                    sentDockHint = true;
                    deliver(onDockHint);
                }
                displayWhenInteractive();
            }
        }

        private void confirm() {
            confirming = false;
            String state = readDockState(readAttachment(resolver));
            if ("ping".equals(state) || "connected".equals(state) || "true".equals(state)) {
                attached = true;
                pendingDisplay = true;
                displayWhenInteractive();
            } else {
                sentDockHint = false;
            }
        }

        private void displayWhenInteractive() {
            if (!pendingDisplay) {
                return;
            }
            if (!power.isInteractive()) {
                sentDockHint = false;
                return;
            }
            sentDockHint = false;
            pendingDisplay = false;
            int batteryLevel = readBatteryLevel(resolver);
            Log.i("DropletPencil", "Attached, battery=" + batteryLevel);
            DiagLog.record("M-Pencil attached");
            deliver(() -> onAttach.show(batteryLevel));
        }

        private void deliver(Runnable callback) {
            main.post(() -> {
                if (readerThread == reader) {
                    callback.run();
                }
            });
        }
    }

    private String readDockState(String hall) {
        if (!"true".equals(hall)) {
            return hall;
        }
        String auxiliary = readSetting(resolver, AUX_STATE);
        // The coil handshake (ping) precedes full connection on MatePad.
        // The hall sensor alone also reports true during charging errors.
        if ("disconnected".equals(auxiliary)) {
            return "false";
        }
        return auxiliary == null ? hall : auxiliary;
    }

    static boolean supportsAttachment(ContentResolver resolver) {
        return readAttachment(resolver) != null;
    }

    void stop() {
        if (observer != null) {
            resolver.unregisterContentObserver(observer);
            observer = null;
        }
        if (workerHandler != null) {
            workerHandler.removeCallbacksAndMessages(null);
            workerHandler = null;
        }
        activePoll = null;
        if (readerThread != null) {
            readerThread.quitSafely();
            readerThread = null;
        }
        main.removeCallbacksAndMessages(null);
    }

    private static String readAttachment(ContentResolver resolver) {
        String state = readSetting(resolver, ATTACHED);
        return "true".equals(state) || "false".equals(state) ? state : null;
    }

    private static String readSetting(ContentResolver resolver, String key) {
        // Read the provider directly when Huawei does not deliver change notifications on Home.
        try (Cursor row = resolver.query(Settings.Global.getUriFor(key),
                new String[]{"value"}, null, null, null)) {
            if (row != null && row.moveToFirst()) {
                String state = row.getString(0);
                if (state != null) {
                    return state;
                }
            }
        } catch (SecurityException ignored) {
            // Some builds only expose named reads through Settings.Global.
        }
        try {
            return Settings.Global.getString(resolver, key);
        } catch (SecurityException ignored) {
            return null;
        }
    }

    private static int readBatteryLevel(ContentResolver resolver) {
        try {
            return Settings.Global.getInt(resolver, LEVEL, -1);
        } catch (SecurityException ignored) {
            return -1;
        }
    }
}
