package local.droplet.poc;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import org.json.JSONException;
import org.json.JSONObject;

final class UpdateChecker {
    static final String RELEASES_URL = "https://github.com/gigabeat89/notidock/releases";
    private static final String LATEST_API = "https://api.github.com/repos/gigabeat89/notidock/releases/latest";
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;

    private UpdateChecker() { }

    static final class Release {
        final String version;
        final String notes;

        Release(String version, String notes) {
            this.version = version;
            this.notes = notes;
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
            return new Release(version, notes);
        } catch (JSONException malformed) {
            throw new IOException("Invalid release metadata", malformed);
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
