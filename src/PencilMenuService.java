package local.droplet.poc;

import android.content.Context;
import android.os.Binder;
import android.util.Log;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

public final class PencilMenuService extends IPencilMenuService.Stub {
    private final int appUid;

    public PencilMenuService(Context context) {
        appUid = context.getApplicationInfo().uid;
    }

    @Override public boolean setEnabled(boolean enabled) {
        if (Binder.getCallingUid() != appUid) {
            throw new SecurityException("Only NotiDock may control M-Pencil Floating Menu");
        }
        try {
            Process command = new ProcessBuilder("/system/bin/pm", enabled ? "enable" : "disable-user",
                    "--user", "current", HuaweiPencilMenu.PACKAGE).start();
            if (!command.waitFor(4, TimeUnit.SECONDS)) {
                command.destroy();
                return false;
            }
            return command.exitValue() == 0;
        } catch (IOException error) {
            Log.w("NotiDockPencilMenu", "Could not run Package Manager", error);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return false;
    }

    @Override public void destroy() {
        System.exit(0);
    }
}
