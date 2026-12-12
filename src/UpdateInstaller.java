package local.droplet.poc;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.HashSet;

public final class UpdateInstaller extends BroadcastReceiver {
    private static Intent result;
    static Runnable resultListener;

    @Override public void onReceive(Context context, Intent intent) {
        result = intent;
        if (resultListener != null) resultListener.run();
    }

    static Intent takeResult() {
        Intent pending = result;
        result = null;
        return pending;
    }

    static boolean isValidUpdate(Context context, File apk, String releaseVersion)
            throws PackageManager.NameNotFoundException {
        PackageManager packages = context.getPackageManager();
        int signingFlag = Build.VERSION.SDK_INT >= 28
                ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo current = packages.getPackageInfo(context.getPackageName(), signingFlag);
        PackageInfo candidate = packages.getPackageArchiveInfo(apk.getAbsolutePath(), signingFlag);
        if (candidate == null || !current.packageName.equals(candidate.packageName)
                || versionCode(candidate) <= versionCode(current)) {
            return false;
        }
        Signature[] currentSigners = signers(current);
        Signature[] candidateSigners = signers(candidate);
        return candidate.versionName != null && UpdateChecker.isNewer(candidate.versionName, current.versionName)
                && !UpdateChecker.isNewer(releaseVersion, candidate.versionName)
                && !UpdateChecker.isNewer(candidate.versionName, releaseVersion)
                && currentSigners != null && currentSigners.length > 0 && candidateSigners != null
                && new HashSet<>(Arrays.asList(currentSigners)).equals(new HashSet<>(Arrays.asList(candidateSigners)));
    }

    private static long versionCode(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    private static Signature[] signers(PackageInfo info) {
        if (Build.VERSION.SDK_INT < 28) return info.signatures;
        return info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
    }

    static void install(Context context, File apk) throws IOException {
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(context.getPackageName());
        params.setSize(apk.length());
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        }

        int id = installer.createSession(params);
        boolean committed = false;
        try (PackageInstaller.Session session = installer.openSession(id)) {
            try (FileInputStream input = new FileInputStream(apk);
                 OutputStream output = session.openWrite("base.apk", 0, apk.length())) {
                byte[] buffer = new byte[32768];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    output.write(buffer, 0, read);
                }
                session.fsync(output);
            }
            Intent callback = new Intent(context, UpdateInstaller.class);
            int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
            PendingIntent result = PendingIntent.getBroadcast(context, id, callback, flags);
            session.commit(result.getIntentSender());
            committed = true;
        } finally {
            if (!committed) installer.abandonSession(id);
        }
    }
}
