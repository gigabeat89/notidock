package local.droplet.poc;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.RemoteException;
import android.provider.Settings;
import android.util.Log;

import rikka.shizuku.Shizuku;

final class HuaweiPencilMenu implements ServiceConnection {
    static final String PACKAGE = "com.huawei.stylus.floatmenu";
    static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";

    private final Context context;
    private final Handler main;
    private final Shizuku.UserServiceArgs service;
    private final Runnable timeout = () -> finish(false);
    private Result result;
    private Change change;

    interface Result {
        void completed(boolean success);
    }

    private interface Change {
        boolean apply(IPencilMenuService service) throws RemoteException;
    }

    HuaweiPencilMenu(Context context, Handler main) {
        this.context = context.getApplicationContext();
        this.main = main;
        service = new Shizuku.UserServiceArgs(new ComponentName(context, PencilMenuService.class))
                .processNameSuffix("pencil_menu").daemon(false).version(2);
    }

    static Boolean enabled(Context context) {
        try {
            return context.getPackageManager().getApplicationInfo(PACKAGE, 0).enabled;
        } catch (PackageManager.NameNotFoundException unavailable) {
            return null;
        }
    }

    static boolean hasPermission() {
        try {
            return Shizuku.pingBinder() && !Shizuku.isPreV11()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (IllegalStateException disconnected) {
            return false;
        }
    }

    void setEnabled(boolean enabled, Result callback) {
        apply(service -> service.setEnabled(enabled) && Boolean.valueOf(enabled).equals(enabled(context)),
                callback);
    }

    static boolean headsUpEnabled(Context context) {
        return Settings.Global.getInt(context.getContentResolver(), PencilMenuService.HEADS_UP_SETTING, 1) != 0;
    }

    void setHeadsUpEnabled(boolean enabled, Result callback) {
        apply(service -> service.setHeadsUpEnabled(enabled) && headsUpEnabled(context) == enabled,
                callback);
    }

    private void apply(Change requested, Result callback) {
        if (result != null) {
            callback.completed(false);
            return;
        }
        change = requested;
        result = callback;
        main.postDelayed(timeout, 8000L);
        try {
            Shizuku.bindUserService(service, this);
        } catch (RuntimeException unavailable) {
            Log.w("NotiDockPencilMenu", "Could not connect to Shizuku", unavailable);
            finish(false);
        }
    }

    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
        Result current = result;
        Change requested = change;
        if (current == null) {
            return;
        }
        new Thread(() -> {
            boolean changed;
            try {
                changed = requested.apply(IPencilMenuService.Stub.asInterface(binder));
            } catch (RemoteException | RuntimeException unavailable) {
                Log.w("NotiDockSystemSettings", "Could not change system setting", unavailable);
                changed = false;
            }
            boolean success = changed;
            main.post(() -> {
                if (result == current) {
                    finish(success);
                }
            });
        }, "NotiDock system settings").start();
    }

    @Override public void onServiceDisconnected(ComponentName name) {
        finish(false);
    }

    private void finish(boolean success) {
        Result current = result;
        cancel();
        if (current != null) {
            current.completed(success);
        }
    }

    void cancel() {
        if (result == null) {
            return;
        }
        result = null;
        change = null;
        main.removeCallbacks(timeout);
        try {
            Shizuku.unbindUserService(service, this, true);
        } catch (RuntimeException disconnected) {
            Log.d("NotiDockPencilMenu", "Shizuku service already disconnected", disconnected);
        }
    }
}
