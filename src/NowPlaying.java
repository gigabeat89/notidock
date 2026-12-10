package local.droplet.poc;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class NowPlaying extends NotificationListenerService {
    private static NowPlaying connected;

    @Override
    public void onListenerConnected() {
        connected = this;
    }

    @Override
    public void onListenerDisconnected() {
        if (connected == this) {
            connected = null;
        }
    }

    @Override
    public void onDestroy() {
        onListenerDisconnected();
        super.onDestroy();
    }

    static final class Track {
        final MediaController session;
        final boolean playing;
        final Drawable artwork;
        final CharSequence title;
        final CharSequence detail;
        final long duration;

        Track(MediaController session, boolean playing, Drawable artwork, CharSequence title,
                CharSequence detail, long duration) {
            this.session = session;
            this.playing = playing;
            this.artwork = artwork;
            this.title = title;
            this.detail = detail;
            this.duration = duration;
        }
    }

    static final class Snapshot {
        final List<Track> tracks = new ArrayList<>();
        final boolean hasAccess;
        final StatusBarNotification recording;

        Snapshot(boolean hasAccess, StatusBarNotification recording) {
            this.hasAccess = hasAccess;
            this.recording = recording;
        }

        Track summary() {
            if (!tracks.isEmpty()) {
                return tracks.get(0);
            }
            return new Track(null, false, null, "Now Playing",
                    hasAccess ? "Nothing is playing" : "Enable Notification access in Droplet", 0);
        }
    }

    static Snapshot current(Context context) {
        List<MediaController> sessions = sessions(context);
        Snapshot snapshot = new Snapshot(sessions != null, recording());
        if (sessions == null) {
            return snapshot;
        }
        List<Track> paused = new ArrayList<>();
        List<String> packages = new ArrayList<>();
        for (MediaController session : sessions) {
            PlaybackState state = session.getPlaybackState();
            if (!isPlaying(state) && (state == null || state.getState() != PlaybackState.STATE_PAUSED
                    || session.getMetadata() == null)) {
                continue;
            }
            if (isPlaying(state)) {
                if (!packages.contains(session.getPackageName())) {
                    packages.add(session.getPackageName());
                    snapshot.tracks.add(describe(context, session, true));
                }
            } else {
                paused.add(describe(context, session, false));
            }
        }
        for (Track track : paused) {
            if (!packages.contains(track.session.getPackageName())) {
                packages.add(track.session.getPackageName());
                snapshot.tracks.add(track);
            }
        }
        return snapshot;
    }

    static Track playingFrom(Context context, String packageName) {
        List<MediaController> sessions = sessions(context);
        if (sessions != null) {
            for (MediaController session : sessions) {
                if (packageName.equals(session.getPackageName()) && isPlaying(session.getPlaybackState())) {
                    return describe(context, session, true);
                }
            }
        }
        return null;
    }

    private static List<MediaController> sessions(Context context) {
        MediaSessionManager manager = context.getSystemService(MediaSessionManager.class);
        try {
            return manager.getActiveSessions(new ComponentName(context, NowPlaying.class));
        } catch (SecurityException noAccess) {
            return null;
        }
    }

    static boolean isPlaying(PlaybackState state) {
        return state != null && state.getState() == PlaybackState.STATE_PLAYING;
    }

    static Track describe(Context context, MediaController session, boolean playing) {
        String app = appLabel(context, session.getPackageName());
        MediaMetadata metadata = session.getMetadata();
        if (metadata == null) {
            return new Track(session, playing, null, app, playing ? "Playing" : "Paused", 0);
        }

        MediaDescription description = metadata.getDescription();
        CharSequence title = metadata.getText(MediaMetadata.METADATA_KEY_TITLE);
        if (TextUtils.isEmpty(title)) {
            title = description.getTitle();
        }
        CharSequence artist = metadata.getText(MediaMetadata.METADATA_KEY_ARTIST);
        if (TextUtils.isEmpty(artist)) {
            artist = description.getSubtitle();
        }
        Bitmap cover = description.getIconBitmap();
        Drawable artwork = cover == null ? null : new BitmapDrawable(context.getResources(), cover);
        String detail = TextUtils.isEmpty(artist) || TextUtils.equals(artist, app)
                ? app : artist + "  ·  " + app;
        return new Track(session, playing, artwork, TextUtils.isEmpty(title) ? app : title,
                detail, metadata.getLong(MediaMetadata.METADATA_KEY_DURATION));
    }

    private static StatusBarNotification recording() {
        if (connected == null) {
            return null;
        }
        StatusBarNotification[] active;
        try {
            active = connected.getActiveNotifications();
        } catch (SecurityException disconnected) {
            return null;
        }
        if (active == null) {
            return null;
        }
        for (StatusBarNotification item : active) {
            String sender = item.getPackageName();
            Notification notification = item.getNotification();
            if (!item.isOngoing()) {
                continue;
            }
            String channel = notification.getChannelId();
            boolean systemRecorder = "com.android.systemui".equals(sender) && channel != null
                    && channel.toLowerCase(Locale.ROOT).replace("_", "").contains("screenrec");
            if ("com.huawei.screenrecorder".equals(sender) || systemRecorder) {
                return item;
            }
        }
        return null;
    }

    private static String appLabel(Context context, String packageName) {
        PackageManager packages = context.getPackageManager();
        try {
            return packages.getApplicationLabel(packages.getApplicationInfo(packageName, 0)).toString();
        } catch (PackageManager.NameNotFoundException unavailable) {
            return packageName;
        }
    }
}
