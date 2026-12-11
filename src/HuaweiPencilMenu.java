package local.droplet.poc;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.RemoteException;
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
    private boolean enable;

    interface Result {
        void completed(boolean success);
    }

    HuaweiPencilMenu(Context context, Handler main) {
        this.context = context.getApplicationContext();
        this.main = main;
        service = new Shizuku.UserServiceArgs(new ComponentName(context, PencilMenuService.class))
                .processNameSuffix("pencil_menu").daemon(false).version(1);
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
        enable = enabled;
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
        boolean requested = enable;
        if (current == null) {
            return;
        }
        new Thread(() -> {
            boolean changed;
            try {
                changed = IPencilMenuService.Stub.asInterface(binder).setEnabled(requested);
            } catch (RemoteException | RuntimeException unavailable) {
                Log.w("NotiDockPencilMenu", "Could not change M-Pencil Floating Menu", unavailable);
                changed = false;
            }
            boolean success = changed && Boolean.valueOf(requested).equals(enabled(context));
            main.post(() -> {
                if (result == current) {
                    finish(success);
                }
            });
        }, "NotiDock pencil menu").start();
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
        main.removeCallbacks(timeout);
        try {
            Shizuku.unbindUserService(service, this, true);
        } catch (RuntimeException disconnected) {
            Log.d("NotiDockPencilMenu", "Shizuku service already disconnected", disconnected);
        }
    }
}
