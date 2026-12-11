package local.droplet.poc;

import android.content.Context;
import android.os.Binder;
import android.util.Log;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

public final class PencilMenuService extends IPencilMenuService.Stub {
    static final String HEADS_UP_SETTING = "heads_up_notifications_enabled";
    private final int appUid;

    public PencilMenuService(Context context) {
        appUid = context.getApplicationInfo().uid;
    }

    @Override public boolean setEnabled(boolean enabled) {
        return runCommand("/system/bin/pm", enabled ? "enable" : "disable-user",
                "--user", "current", HuaweiPencilMenu.PACKAGE);
    }

    @Override public boolean setHeadsUpEnabled(boolean enabled) {
        return runCommand("/system/bin/settings", "put", "global", HEADS_UP_SETTING,
                enabled ? "1" : "0");
    }

    private boolean runCommand(String... args) {
        if (Binder.getCallingUid() != appUid) {
            throw new SecurityException("Only NotiDock may change these system settings");
        }
        try {
            Process command = new ProcessBuilder(args).start();
            if (!command.waitFor(4, TimeUnit.SECONDS)) {
                command.destroy();
                return false;
            }
            return command.exitValue() == 0;
        } catch (IOException error) {
            Log.w("NotiDockSystemSettings", "Could not change system setting", error);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return false;
    }

    @Override public void destroy() {
        System.exit(0);
    }
}
