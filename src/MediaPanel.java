package local.droplet.poc;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;

final class MediaPanel {
    private static final int MINT = 0xffa9f0ca;
    private static final int MUTED = 0xffb4bdc6;
    static final int CARD_HEIGHT = 176;
    static final int HEADER_HEIGHT = 42;
    static final int ARTWORK_CORNER_DP = 9;
    static final int ARTWORK_BACKGROUND = 0xff18272b;
    private static final int NOTCH_ARTWORK_SIZE = 36;
    static final int RECORDING_HEIGHT = 58;

    private MediaPanel() {}

    static void populate(LinearLayout stack, NowPlaying.Snapshot snapshot, int compactWidth) {
        Context context = stack.getContext();
        LinearLayout card;
        if (snapshot.track != null) {
            card = new PlayerCard(context, snapshot.track, compactWidth);
        } else if (snapshot.recording != null) {
            card = recordingCard(context, snapshot.recording);
        } else {
            return;
        }
        if (compactWidth > 0) {
            // The expanding notch draws the card background as a single shape.
            card.setBackground(null);
        }
        stack.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, height(snapshot))));
    }

    static int height(NowPlaying.Snapshot snapshot) {
        if (snapshot.track != null) {
            return CARD_HEIGHT;
        }
        return snapshot.recording == null ? 0 : RECORDING_HEIGHT;
    }

    private static LinearLayout recordingCard(Context context, StatusBarNotification recording) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(context, 16), 0, dp(context, 16), 0);
        row.setBackground(cardBackground(context, false));
        TextView label = text(context, 14, Color.WHITE);
        label.setText("●   Screen recording");
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
        long started = recording.getNotification().when;
        if (started > 0 && started <= System.currentTimeMillis()) {
            TextView elapsed = text(context, 13, 0xffffa99e);
            elapsed.setText(time(System.currentTimeMillis() - started));
            row.addView(elapsed);
        }
        return row;
    }

    static final class PlayerCard extends LinearLayout {
        private final MediaController session;
        private final LinearLayout header;
        private final LinearLayout timeline;
        private final LinearLayout controls;
        private final ImageView waveform;
        private final Drawable equalizer;
        private final ImageView artwork;
        private final TextView title;
        private final TextView subtitle;
        private final TextView elapsed;
        private final TextView total;
        private final SeekBar scrubber;
        private final ImageButton previous;
        private final ImageButton toggle;
        private final ImageButton next;
        private final PlaybackOrder playbackOrder;
        private final Handler main = new Handler(Looper.getMainLooper());
        private boolean seeking;
        private long duration;
        private Boolean shownPlaying;

        private final MediaController.Callback callbacks = new MediaController.Callback() {
            @Override public void onMetadataChanged(MediaMetadata metadata) {
                setTrack(NowPlaying.describe(getContext(), session, NowPlaying.isPlaying(session.getPlaybackState())));
            }

            @Override public void onPlaybackStateChanged(PlaybackState state) { refreshControls(); }

            @Override public void onSessionDestroyed() { refreshControls(); }
        };

        private final Runnable tick = new Runnable() {
            @Override public void run() {
                refreshControls();
                scheduleTickIfNeeded();
            }
        };

        private void scheduleTickIfNeeded() {
            main.removeCallbacks(tick);
            if (isAttachedToWindow() && Boolean.TRUE.equals(shownPlaying)
                    && timeline.getVisibility() == VISIBLE) {
                main.postDelayed(tick, 1000L);
            }
        }

        PlayerCard(Context context, NowPlaying.Track track, int compactWidth) {
            super(context);
            session = track.session;
            setOrientation(VERTICAL);
            setPadding(dp(context, 18), dp(context, 14), dp(context, 18), dp(context, 16));
            if (compactWidth > 0) {
                // The compact header moves up into the padding reserved for controls.
                setClipToPadding(false);
            }
            setBackground(cardBackground(context, true));

            header = new LinearLayout(context);
            header.setGravity(Gravity.CENTER_VERTICAL);
            addView(header, new LinearLayout.LayoutParams(-1, dp(context, HEADER_HEIGHT)));
            artwork = new ImageView(context);
            artwork.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable coverMask = new GradientDrawable();
            coverMask.setColor(ARTWORK_BACKGROUND);
            coverMask.setCornerRadius(dp(context, ARTWORK_CORNER_DP));
            artwork.setBackground(coverMask);
            artwork.setClipToOutline(true);
            int artworkSize = dp(context, compactWidth > 0 ? NOTCH_ARTWORK_SIZE : HEADER_HEIGHT);
            header.addView(artwork, new LinearLayout.LayoutParams(artworkSize, artworkSize));

            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(VERTICAL);
            LinearLayout.LayoutParams labelLayout = new LinearLayout.LayoutParams(0, -2, 1f);
            int labelMargin = dp(context, 10);
            labelLayout.setMarginStart(labelMargin);
            if (compactWidth > 0) {
                int reservedWidth = 2 * getPaddingLeft() + artworkSize
                        + labelMargin + dp(context, 30);
                labelLayout.width = Math.max(0, compactWidth - reservedWidth);
                labelLayout.weight = 0;
            }
            header.addView(labels, labelLayout);
            title = text(context, compactWidth > 0 ? 14 : 15, Color.WHITE);
            subtitle = text(context, compactWidth > 0 ? 11 : 12, MUTED);
            if (compactWidth > 0) {
                title.setIncludeFontPadding(false);
                subtitle.setIncludeFontPadding(false);
                subtitle.setPadding(0, dp(context, 2), 0, 0);
            }
            labels.addView(title);
            labels.addView(subtitle);
            if (compactWidth > 0) {
                header.addView(new View(context), new LinearLayout.LayoutParams(0, 0, 1f));
                waveform = new ImageView(context);
                equalizer = new PlayingEqualizer();
                waveform.setImageDrawable(equalizer);
                LinearLayout.LayoutParams waveformLayout = new LinearLayout.LayoutParams(
                        dp(context, 24), dp(context, 24));
                waveformLayout.leftMargin = dp(context, 6);
                header.addView(waveform, waveformLayout);
            } else {
                waveform = null;
                equalizer = null;
            }

            timeline = new LinearLayout(context);
            timeline.setOrientation(VERTICAL);
            LinearLayout.LayoutParams timelineLayout = new LinearLayout.LayoutParams(-1, dp(context, 44));
            timelineLayout.topMargin = dp(context, 4);
            addView(timeline, timelineLayout);
            elapsed = timeLabel(context);
            total = timeLabel(context);
            scrubber = new SeekBar(context);
            scrubber.setContentDescription("Playback position");
            scrubber.setMax(1000);
            scrubber.setProgressTintList(ColorStateList.valueOf(MINT));
            scrubber.setThumbTintList(ColorStateList.valueOf(MINT));
            int thumbInset = dp(context, 6);
            scrubber.setPadding(thumbInset, 0, thumbInset, 0);
            timeline.addView(scrubber, new LinearLayout.LayoutParams(-1, dp(context, 27)));
            LinearLayout times = new LinearLayout(context);
            times.setPadding(thumbInset, 0, thumbInset, 0);
            times.addView(elapsed, new LinearLayout.LayoutParams(0, -2, 1f));
            times.addView(total, new LinearLayout.LayoutParams(-2, -2));
            timeline.addView(times, new LinearLayout.LayoutParams(-1, -2));
            scrubber.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onStartTrackingTouch(SeekBar bar) { seeking = true; }

                @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    if (fromUser) {
                        elapsed.setText(time(duration * progress / bar.getMax()));
                    }
                }

                @Override public void onStopTrackingTouch(SeekBar bar) {
                    seeking = false;
                    if (bar.isEnabled()) {
                        session.getTransportControls().seekTo(duration * bar.getProgress() / bar.getMax());
                    }
                }
            });

            controls = new LinearLayout(context);
            controls.setGravity(Gravity.CENTER);
            addView(controls, new LinearLayout.LayoutParams(-1, 0, 1f));
            ImageButton shuffle = button(controls, R.drawable.ic_media_shuffle, "Shuffle", false);
            previous = button(controls, R.drawable.ic_media_previous, "Previous track", false);
            previous.setOnClickListener(view -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                    session.getTransportControls()::skipToPrevious));
            toggle = button(controls, R.drawable.ic_media_play, "Play", true);
            toggle.setOnClickListener(view -> {
                MediaController.TransportControls transport = session.getTransportControls();
                if (NowPlaying.isPlaying(session.getPlaybackState())) {
                    sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE, transport::pause);
                } else {
                    sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY, transport::play);
                }
            });
            next = button(controls, R.drawable.ic_media_next, "Next track", false);
            next.setOnClickListener(view -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT,
                    session.getTransportControls()::skipToNext));
            ImageButton repeat = button(controls, R.drawable.ic_media_repeat, "Repeat", false);
            playbackOrder = new PlaybackOrder(session, repeat, shuffle, main, MINT, MUTED);
            setTrack(track);
        }

        private void sendMediaKey(int keyCode, Runnable fallback) {
            // Huawei's media-key dispatcher can reach players that ignore direct transport calls.
            // Only use it when the displayed player is the sole active session.
            if (!NowPlaying.isOnlyActiveSession(getContext(), session)) {
                fallback.run();
                return;
            }
            AudioManager audio = getContext().getSystemService(AudioManager.class);
            audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
            audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
        }

        MediaController session() {
            return session;
        }

        boolean canOpenAt(float screenX, float screenY) {
            return containsPoint(this, screenX, screenY)
                    && !containsPoint(scrubber, screenX, screenY)
                    && !overPlaybackButton(screenX, screenY);
        }

        private boolean overPlaybackButton(float screenX, float screenY) {
            for (int i = 0; i < controls.getChildCount(); i++) {
                if (containsPoint(controls.getChildAt(i), screenX, screenY)) {
                    return true;
                }
            }
            return false;
        }

        private boolean containsPoint(View view, float screenX, float screenY) {
            Rect bounds = new Rect();
            if (!view.getLocalVisibleRect(bounds)) {
                return false;
            }
            int[] origin = new int[2];
            view.getLocationOnScreen(origin);
            bounds.offset(origin[0], origin[1]);
            return bounds.contains((int) screenX, (int) screenY);
        }

        void setExpansion(float inset, float headerOffset, float reveal, boolean interactive) {
            header.setTranslationX(inset);
            header.setTranslationY(headerOffset);
            waveform.setTranslationX(-2f * inset);
            timeline.setAlpha(reveal);
            controls.setAlpha(reveal);
            timeline.setTranslationY(headerOffset);
            controls.setTranslationY(headerOffset);
            int accessibility = interactive ? IMPORTANT_FOR_ACCESSIBILITY_AUTO
                    : IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS;
            timeline.setImportantForAccessibility(accessibility);
            controls.setImportantForAccessibility(accessibility);
            timeline.setVisibility(reveal > 0f ? VISIBLE : INVISIBLE);
            controls.setVisibility(reveal > 0f ? VISIBLE : INVISIBLE);
            scheduleTickIfNeeded();
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            session.registerCallback(callbacks, main);
            refreshControls();
            scheduleTickIfNeeded();
            updateWaveform(Boolean.TRUE.equals(shownPlaying));
        }

        @Override public void onVisibilityAggregated(boolean isVisible) {
            super.onVisibilityAggregated(isVisible);
            updateWaveform(isVisible && Boolean.TRUE.equals(shownPlaying));
            if (isVisible) {
                scheduleTickIfNeeded();
            } else {
                main.removeCallbacks(tick);
            }
        }

        @Override protected void onDetachedFromWindow() {
            if (equalizer != null) {
                ((Animatable) equalizer).stop();
            }
            playbackOrder.cancel();
            session.unregisterCallback(callbacks);
            main.removeCallbacksAndMessages(null);
            super.onDetachedFromWindow();
        }

        private void updateWaveform(boolean playing) {
            if (waveform == null) {
                return;
            }
            waveform.setVisibility(playing ? VISIBLE : INVISIBLE);
            if (playing && isAttachedToWindow() && isShown()) {
                ((Animatable) equalizer).start();
            } else {
                ((Animatable) equalizer).stop();
            }
        }

        private void setTrack(NowPlaying.Track track) {
            Drawable cover = track.artwork;
            artwork.setImageDrawable(cover == null ? getContext().getDrawable(R.drawable.ic_now_playing) : cover);
            title.setText(track.title);
            subtitle.setText(track.detail);
            duration = Math.max(0, track.duration);
            refreshControls();
        }

        private void refreshControls() {
            PlaybackState state = session.getPlaybackState();
            boolean playing = NowPlaying.isPlaying(state);
            long actions = state == null ? 0 : state.getActions();
            boolean canToggle = (actions & (PlaybackState.ACTION_PLAY_PAUSE
                    | (playing ? PlaybackState.ACTION_PAUSE : PlaybackState.ACTION_PLAY))) != 0;
            if (shownPlaying == null || shownPlaying != playing) {
                shownPlaying = playing;
                updateWaveform(playing);
                toggle.setImageResource(playing ? R.drawable.ic_media_pause : R.drawable.ic_media_play);
                toggle.setContentDescription(playing ? "Pause" : "Play");
                scheduleTickIfNeeded();
            }
            enabled(toggle, canToggle);
            enabled(previous, (actions & PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0);
            enabled(next, (actions & PlaybackState.ACTION_SKIP_TO_NEXT) != 0);
            playbackOrder.refresh(state);
            scrubber.setEnabled(duration > 0 && (actions & PlaybackState.ACTION_SEEK_TO) != 0);
            total.setText(duration > 0 ? time(duration) : "–:––");
            if (!seeking) {
                long position = state == null ? 0 : state.getPosition();
                if (playing && state.getLastPositionUpdateTime() > 0) {
                    position += (long) ((SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime())
                            * state.getPlaybackSpeed());
                }
                position = duration > 0 ? Math.max(0, Math.min(duration, position)) : Math.max(0, position);
                elapsed.setText(time(position));
                scrubber.setProgress(duration > 0 ? (int) (position * scrubber.getMax() / duration) : 0);
            }
        }

    }

    private static ImageButton button(LinearLayout parent, int icon, String label, boolean primary) {
        Context context = parent.getContext();
        ImageButton button = new ImageButton(context);
        button.setImageResource(icon);
        button.setImageTintList(ColorStateList.valueOf(primary ? 0xff102a26 : Color.WHITE));
        button.setContentDescription(label);
        button.setStateListAnimator(null);
        button.setElevation(0f);
        button.setTranslationZ(0f);
        button.setOutlineProvider(null);
        int inset = dp(context, primary ? 1 : 3);
        StateListDrawable surface = new StateListDrawable();
        surface.addState(new int[]{android.R.attr.state_pressed},
                circle(primary ? 0xff88d0ac : 0xff354247));
        surface.addState(new int[0], circle(primary ? MINT : 0xff232c30));
        button.setBackground(new InsetDrawable(surface, inset));
        button.setPadding(0, 0, 0, 0);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        parent.addView(button, buttonLayout(context, primary));
        return button;
    }

    private static GradientDrawable circle(int color) {
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(color);
        return circle;
    }

    private static LinearLayout.LayoutParams buttonLayout(Context context, boolean primary) {
        int size = dp(context, primary ? 54 : 48);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(size, size);
        layout.setMargins(dp(context, 4), 0, dp(context, 4), 0);
        return layout;
    }

    private static TextView timeLabel(Context context) {
        TextView label = text(context, 11, MUTED);
        label.setFontFeatureSettings("'tnum'");
        label.setIncludeFontPadding(false);
        return label;
    }

    private static void enabled(ImageButton button, boolean enabled) {
        button.setEnabled(enabled);
        button.setAlpha(enabled ? 1f : 0.4f);
    }

    private static TextView text(Context context, int size, int color) {
        TextView view = new TextView(context);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        return view;
    }

    private static GradientDrawable cardBackground(Context context, boolean media) {
        GradientDrawable card = new GradientDrawable();
        card.setColor(Color.BLACK);
        card.setCornerRadius(dp(context, 20));
        card.setStroke(dp(context, 1), media ? 0xff2a4944 : 0xff52333b);
        return card;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static String time(long millis) {
        long seconds = Math.max(0, millis) / 1000;
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }
}
