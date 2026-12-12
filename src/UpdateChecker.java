package local.droplet.poc;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class UpdateChecker {
    static final String RELEASES_URL = "https://github.com/gigabeat89/notidock/releases";
    private static final String LATEST_API = "https://api.github.com/repos/gigabeat89/notidock/releases/latest";
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;
    private static final long MAX_APK_BYTES = 100L * 1024 * 1024;
    private static final String ASSET_PREFIX = RELEASES_URL + "/download/";

    private UpdateChecker() { }

    static final class Release {
        final String version;
        final String notes;
        final String apkUrl;

        Release(String version, String notes, String apkUrl) {
            this.version = version;
            this.notes = notes;
            this.apkUrl = apkUrl;
        }
    }

    /** A 404 covers both an empty release list and a repository that requires sign-in. */
    static Release fetchLatest(String installedVersion) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(LATEST_API).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(8000);
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        connection.setRequestProperty("User-Agent", "NotiDock/" + installedVersion);
        try {
            int status = connection.getResponseCode();
            if (status == HttpURLConnection.HTTP_NOT_FOUND) return null;
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("GitHub API returned HTTP " + status);
            }
            try (InputStream stream = connection.getInputStream()) {
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int read;
                while ((read = stream.read(buffer)) != -1) {
                    if (body.size() + read > MAX_RESPONSE_BYTES) throw new IOException("Response too large");
                    body.write(buffer, 0, read);
                }
                return parseRelease(new String(body.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally {
            connection.disconnect();
        }
    }

    static Release parseRelease(String json) throws IOException {
        try {
            JSONObject payload = new JSONObject(json);
            String version = normalize(payload.optString("tag_name"));
            if (!version.matches("[0-9]{1,9}(\\.[0-9]{1,9})*")) {
                throw new IOException("Invalid release version");
            }
            String notes = payload.optString("body", "").trim();
            if (notes.length() > 1200) notes = notes.substring(0, 1200).trim() + "…";
            return new Release(version, notes, findApk(payload.optJSONArray("assets")));
        } catch (JSONException malformed) {
            throw new IOException("Invalid release metadata", malformed);
        }
    }

    private static String findApk(JSONArray assets) {
        if (assets == null) return null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null || !"uploaded".equals(asset.optString("state"))) continue;
            String name = asset.optString("name").toLowerCase(Locale.ROOT);
            String url = asset.optString("browser_download_url");
            if ((name.equals("droplet-poc.apk") || name.matches("notidock(?:-v?[0-9.]+)?\\.apk"))
                    && url.startsWith(ASSET_PREFIX)) {
                return url;
            }
        }
        return null;
    }

    static File downloadApk(File cacheDir, Release release, String installedVersion) throws IOException {
        URL url = new URL(release.apkUrl);
        for (int hop = 0; hop <= 5; hop++) {
            String host = url.getHost();
            boolean githubAsset = "github.com".equalsIgnoreCase(host)
                    && url.toString().startsWith(ASSET_PREFIX);
            boolean githubStorage = "release-assets.githubusercontent.com".equalsIgnoreCase(host)
                    || "objects.githubusercontent.com".equalsIgnoreCase(host);
            if (!"https".equals(url.getProtocol()) || (!githubAsset && !githubStorage)) {
                throw new IOException("Unexpected APK download host");
            }
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(30000);
            connection.setRequestProperty("User-Agent", "NotiDock/" + installedVersion);
            try {
                int status = connection.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException("Missing APK redirect");
                    url = new URL(url, location);
                    continue;
                }
                if (status != HttpURLConnection.HTTP_OK) {
                    throw new IOException("APK download returned HTTP " + status);
                }
                return saveApk(cacheDir, connection);
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("Too many APK redirects");
    }

    private static File saveApk(File cacheDir, HttpURLConnection connection) throws IOException {
        long size = connection.getContentLengthLong();
        if (size > MAX_APK_BYTES) throw new IOException("APK too large");
        File apk = File.createTempFile("notidock-update-", ".apk", cacheDir);
        boolean complete = false;
        try {
            try (InputStream in = connection.getInputStream(); FileOutputStream out = new FileOutputStream(apk)) {
                byte[] buffer = new byte[32768];
                long downloaded = 0;
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                    downloaded += read;
                    if (downloaded > MAX_APK_BYTES) throw new IOException("APK too large");
                    out.write(buffer, 0, read);
                }
                if (downloaded == 0 || (size >= 0 && downloaded != size)) {
                    throw new IOException("Incomplete APK download");
                }
            }
            complete = true;
            return apk;
        } finally {
            if (!complete) apk.delete();
        }
    }

    static boolean isNewer(String candidate, String installed) {
        String[] latest = normalize(candidate).split("\\.");
        String[] current = normalize(installed).split("\\.");
        for (int index = 0; index < Math.max(latest.length, current.length); index++) {
            int left = index < latest.length ? Integer.parseInt(latest[index]) : 0;
            int right = index < current.length ? Integer.parseInt(current[index]) : 0;
            if (left != right) return left > right;
        }
        return false;
    }

    private static String normalize(String version) {
        String trimmed = version.trim();
        return trimmed.startsWith("v") || trimmed.startsWith("V") ? trimmed.substring(1) : trimmed;
    }
}
