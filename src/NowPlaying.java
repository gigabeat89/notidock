package local.droplet.poc;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class NowPlaying extends NotificationListenerService {
    private static NowPlaying connected;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<MediaSession.Token, TrackWatch> trackWatches = new HashMap<>();
    private final MediaSessionManager.OnActiveSessionsChangedListener activeSessions = this::watchSessions;
    private MediaSessionManager sessionManager;
    private String recordingKey;

    @Override
    public void onNotificationPosted(StatusBarNotification item) {
        if (isRecording(item) && !item.getKey().equals(recordingKey)) {
            recordingKey = item.getKey();
            StatusBarGestureService.offer(new NotchEntry(new Snapshot(null, true, item)));
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification item) {
        if (item.getKey().equals(recordingKey)) {
            recordingKey = null;
        }
    }

    @Override
    public void onListenerConnected() {
        connected = this;
        if (sessionManager == null) {
            MediaSessionManager manager = getSystemService(MediaSessionManager.class);
            try {
                manager.addOnActiveSessionsChangedListener(activeSessions,
                        new ComponentName(this, NowPlaying.class), main);
                sessionManager = manager;
                watchSessions(sessions(this));
            } catch (SecurityException unavailable) {
                // Access can be revoked while the listener is connecting.
            }
        }
    }

    @Override
    public void onListenerDisconnected() {
        if (connected == this) {
            connected = null;
        }
        if (sessionManager != null) {
            sessionManager.removeOnActiveSessionsChangedListener(activeSessions);
            sessionManager = null;
        }
        for (TrackWatch watch : trackWatches.values()) {
            watch.session.unregisterCallback(watch);
        }
        trackWatches.clear();
    }

    @Override
    public void onDestroy() {
        onListenerDisconnected();
        super.onDestroy();
    }

    private void watchSessions(List<MediaController> sessions) {
        if (sessionManager == null) {
            return;
        }
        Set<MediaSession.Token> active = new HashSet<>();
        if (sessions != null) {
            for (MediaController session : sessions) {
                MediaSession.Token token = session.getSessionToken();
                active.add(token);
                if (!trackWatches.containsKey(token)) {
                    TrackWatch watch = new TrackWatch(session);
                    trackWatches.put(token, watch);
                    session.registerCallback(watch, main);
                }
            }
        }
        trackWatches.entrySet().removeIf(entry -> {
            if (active.contains(entry.getKey())) {
                return false;
            }
            TrackWatch watch = entry.getValue();
            watch.session.unregisterCallback(watch);
            return true;
        });
    }

    private final class TrackWatch extends MediaController.Callback {
        private final MediaController session;
        private String song;
        private boolean newSong;

        TrackWatch(MediaController session) {
            this.session = session;
            song = songKey(session.getMetadata());
        }

        @Override public void onMetadataChanged(MediaMetadata metadata) {
            String updated = songKey(metadata);
            if (updated != null && !updated.equals(song)) {
                newSong = song != null;
                song = updated;
                showIfReady(session.getPlaybackState());
            }
        }

        @Override public void onPlaybackStateChanged(PlaybackState state) {
            showIfReady(state);
        }

        private void showIfReady(PlaybackState state) {
            boolean playing = isPlaying(state);
            if (newSong && (playing || (state != null && state.getState() == PlaybackState.STATE_PAUSED))) {
                newSong = false;
                if (connected == NowPlaying.this && MainActivity.trackChangeNotifications(NowPlaying.this)) {
                    StatusBarGestureService.trackChanged(describe(NowPlaying.this, session, playing));
                }
            }
        }
    }

    private static String songKey(MediaMetadata metadata) {
        if (metadata == null) {
            return null;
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
        return TextUtils.isEmpty(title) ? null : title.toString() + "\u0000" + (artist == null ? "" : artist);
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
        final Track track;
        final boolean hasAccess;
        final StatusBarNotification recording;

        Snapshot(Track track, boolean hasAccess, StatusBarNotification recording) {
            this.track = track;
            this.hasAccess = hasAccess;
            this.recording = recording;
        }

        Track summary() {
            if (track != null) {
                return track;
            }
            return new Track(null, false, null, "Now Playing",
                    hasAccess ? "Nothing is playing" : "Enable Notification access in NotiDock", 0);
        }
    }

    static Snapshot current(Context context, Map<String, Long> lastOpened) {
        List<MediaController> sessions = sessions(context);
        Track track = sessions == null ? null : selectTrack(context, sessions, lastOpened);
        return new Snapshot(track, sessions != null, track == null ? recording() : null);
    }

    private static Track selectTrack(Context context, List<MediaController> sessions,
            Map<String, Long> lastOpened) {
        MediaController latest = null;
        long latestUse = Long.MIN_VALUE;
        for (MediaController session : sessions) {
            PlaybackState state = session.getPlaybackState();
            if (isPlaying(state)) {
                return describe(context, session, true);
            }
            if (state == null || state.getState() != PlaybackState.STATE_PAUSED
                    || session.getMetadata() == null) {
                continue;
            }
            long lastUse = lastOpened.getOrDefault(session.getPackageName(),
                    state.getLastPositionUpdateTime());
            if (lastUse > latestUse) {
                latest = session;
                latestUse = lastUse;
            }
        }
        return latest == null ? null : describe(context, latest, false);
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

    static Track playingTrackOutside(Context context, String foregroundPackage) {
        List<MediaController> sessions = sessions(context);
        if (sessions != null) {
            for (MediaController session : sessions) {
                if (!session.getPackageName().equals(foregroundPackage) && isPlaying(session.getPlaybackState())) {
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
            if (isRecording(item)) {
                return item;
            }
        }
        return null;
    }

    private static boolean isRecording(StatusBarNotification item) {
        if (!item.isOngoing()) {
            return false;
        }
        String sender = item.getPackageName();
        String channel = item.getNotification().getChannelId();
        return "com.huawei.screenrecorder".equals(sender)
                || ("com.android.systemui".equals(sender) && channel != null
                && channel.toLowerCase(Locale.ROOT).replace("_", "").contains("screenrec"));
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
