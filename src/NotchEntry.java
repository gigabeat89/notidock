package local.droplet.poc;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

final class NotchEntry {
    static final String PENCIL = "m-pencil";
    static final String SAMPLE_MUSIC = "sample-music";
    static final String APP_NOTICE = "notification:";
    private static final int CHARGING_GREEN = 0xff6deba3;

    final String key;
    final String notificationKey;
    final NowPlaying.Snapshot media;
    private final int battery;
    private final boolean pencil;
    final Drawable art;
    private final CharSequence title;
    final CharSequence message;
    private final Drawable statusIcon;
    boolean expanded;

    NotchEntry(NowPlaying.Snapshot media) {
        this.media = media;
        notificationKey = null;
        key = media.track != null ? media.track.session.getPackageName()
                : media.recording != null ? media.recording.getPackageName() : "now-playing";
        battery = -1;
        pencil = false;
        art = null;
        title = null;
        message = null;
        statusIcon = null;
    }

    NotchEntry(int battery) {
        this(PENCIL, null, "M-Pencil", null, null, battery, null);
    }

    NotchEntry(String key, Drawable art, CharSequence title, CharSequence message, Drawable statusIcon) {
        this(key, art, title, message, statusIcon, -1, null);
    }

    NotchEntry(String packageName, String notificationKey, Drawable art, CharSequence title,
            CharSequence message) {
        this(APP_NOTICE + packageName, art, title, message, null, -1, notificationKey);
    }

    private NotchEntry(String key, Drawable art, CharSequence title, CharSequence message,
            Drawable statusIcon, int battery, String notificationKey) {
        this.key = key;
        this.notificationKey = notificationKey;
        this.art = art;
        this.title = title;
        this.message = message;
        this.statusIcon = statusIcon;
        this.battery = battery;
        pencil = PENCIL.equals(key);
        media = null;
    }

    boolean isAppNotice() {
        return key.startsWith(APP_NOTICE);
    }

    boolean canExpand() {
        return media != null && media.track != null;
    }

    boolean isMusicCard() {
        return canExpand() || SAMPLE_MUSIC.equals(key);
    }

    boolean isPlaying() {
        return canExpand() && NowPlaying.isPlaying(media.track.session.getPlaybackState());
    }

    int height() {
        return canExpand() ? MediaPanel.CARD_HEIGHT : MediaPanel.RECORDING_HEIGHT;
    }

    CharSequence label() {
        if (media == null) {
            return title;
        }
        return media.recording != null ? "Screen recording" : media.summary().title;
    }

    void populate(LinearLayout stack, int compactWidth) {
        Context context = stack.getContext();
        if (media != null && MediaPanel.height(media) > 0) {
            MediaPanel.populate(stack, media, compactWidth);
            return;
        }
        if (pencil) {
            populatePencil(stack, compactWidth);
            return;
        }
        LinearLayout row = new LinearLayout(context);
        row.setPadding(dp(context, 18), 0, dp(context, 18), 0);
        row.setGravity(Gravity.CENTER_VERTICAL);
        boolean appNotice = isAppNotice();
        ImageView icon = new ImageView(context);
        if (art == null) {
            icon.setImageResource(R.drawable.ic_now_playing);
        } else {
            icon.setImageDrawable(cardArtwork(context));
        }
        if (appNotice || SAMPLE_MUSIC.equals(key)) {
            styleNotificationIcon(icon);
        } else {
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        }
        row.addView(icon, new LinearLayout.LayoutParams(dp(context, 38), dp(context, appNotice ? 38 : 40)));

        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setGravity(Gravity.START);
        LinearLayout.LayoutParams labelLayout = new LinearLayout.LayoutParams(0, -2, 1f);
        labelLayout.leftMargin = dp(context, 10);
        row.addView(labels, labelLayout);
        labels.addView(text(context, label(), 14, Color.WHITE, appNotice));
        CharSequence detailText = media == null ? message : media.summary().detail;
        Drawable marker = statusIcon;
        if (!TextUtils.isEmpty(detailText) || marker != null) {
            TextView detail = text(context, detailText, 12, 0xffbdc9cf, appNotice);
            if (marker != null) {
                int size = dp(context, 14);
                marker.setBounds(0, 0, size, size);
                detail.setCompoundDrawablesRelative(marker, null, null, null);
                detail.setCompoundDrawablePadding(dp(context, 4));
            }
            labels.addView(detail);
        }
        if (SAMPLE_MUSIC.equals(key)) {
            int size = dp(context, 36);
            row.addView(new MusicChip(context, null), new LinearLayout.LayoutParams(size, size));
        }
        stack.addView(row, new LinearLayout.LayoutParams(-1, dp(context, height())));
    }

    private void populatePencil(LinearLayout stack, int compactWidth) {
        Context context = stack.getContext();
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(context, 18), 0, dp(context, 20), 0);
        stack.addView(row, new LinearLayout.LayoutParams(compactWidth, dp(context, height())));

        ImageView artwork = new ImageView(context);
        artwork.setImageResource(R.drawable.pen_widget_tip);
        artwork.setScaleType(ImageView.ScaleType.FIT_CENTER);
        row.addView(artwork, new LinearLayout.LayoutParams(0, dp(context, 48), 1f));

        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setGravity(Gravity.END);
        LinearLayout.LayoutParams labelLayout = new LinearLayout.LayoutParams(-2, -2);
        labelLayout.setMarginStart(dp(context, 8));
        row.addView(labels, labelLayout);

        TextView heading = text(context, title, 14, Color.WHITE);
        heading.setIncludeFontPadding(false);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setGravity(Gravity.END);
        labels.addView(heading);

        if (battery < 0 || battery > 100) {
            TextView attached = text(context, "Attached", 12, 0xffbdc9cf);
            attached.setIncludeFontPadding(false);
            attached.setGravity(Gravity.END);
            labels.addView(attached);
            return;
        }

        LinearLayout status = new LinearLayout(context);
        status.setGravity(Gravity.CENTER_VERTICAL);
        labels.addView(status);

        TextView charging = text(context, "Charging", 12, CHARGING_GREEN);
        charging.setIncludeFontPadding(false);
        Drawable bolt = context.getDrawable(R.drawable.ic_pencil_monitor).mutate();
        bolt.setTint(CHARGING_GREEN);
        int boltSize = dp(context, 14);
        bolt.setBounds(0, 0, boltSize, boltSize);
        charging.setCompoundDrawablesRelative(bolt, null, null, null);
        charging.setCompoundDrawablePadding(dp(context, 3));
        status.addView(charging);

        TextView percentage = text(context, battery + "%", 18, Color.WHITE);
        percentage.setIncludeFontPadding(false);
        percentage.setTypeface(Typeface.DEFAULT_BOLD);
        percentage.setFontFeatureSettings("tnum");
        LinearLayout.LayoutParams percentageLayout = new LinearLayout.LayoutParams(-2, -2);
        percentageLayout.setMarginStart(dp(context, 8));
        status.addView(percentage, percentageLayout);
    }

    View chip(Context context, boolean left) {
        if (pencil) {
            return new PencilTile(context, battery);
        }
        if (SAMPLE_MUSIC.equals(key)) {
            return new MusicChip(context, null);
        }
        if (!left && canExpand()) {
            return new MusicChip(context, media.track.session);
        }
        ImageView icon = new ImageView(context);
        Drawable drawable = notificationKey == null ? null : cardArtwork(context);
        if (drawable == null) {
            try {
                drawable = context.getPackageManager().getApplicationIcon(key);
            } catch (PackageManager.NameNotFoundException unavailable) {
                drawable = context.getDrawable(R.drawable.ic_now_playing);
            }
        }
        icon.setImageDrawable(drawable);
        if (isAppNotice()) {
            styleNotificationIcon(icon);
            return icon;
        }
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int padding = dp(context, 5);
        icon.setPadding(padding, padding, padding, padding);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xff17191b);
        background.setCornerRadius(dp(context, 11));
        icon.setBackground(background);
        return icon;
    }

    private static void styleNotificationIcon(ImageView icon) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(MediaPanel.ARTWORK_BACKGROUND);
        mask.setCornerRadius(dp(icon.getContext(), MediaPanel.ARTWORK_CORNER_DP));
        icon.setBackground(mask);
        icon.setClipToOutline(true);
        icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
    }

    private Drawable cardArtwork(Context context) {
        if (art == null) return null;
        Drawable.ConstantState state = art.getConstantState();
        return state != null ? state.newDrawable(context.getResources()).mutate() : art;
    }

    private static final class MusicChip extends ImageView {
        private final MediaController session;
        private final PlayingEqualizer waveform = new PlayingEqualizer();
        private final MediaController.Callback callback = new MediaController.Callback() {
            @Override public void onPlaybackStateChanged(PlaybackState state) {
                updateWaveform(NowPlaying.isPlaying(state));
            }

            @Override public void onSessionDestroyed() {
                waveform.stop();
            }
        };

        MusicChip(Context context, MediaController session) {
            super(context);
            this.session = session;
            int padding = dp(context, 7);
            setPadding(padding, padding, padding, padding);
            setImageDrawable(waveform);
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (session != null) session.registerCallback(callback);
            updateWaveform(isPlaying());
        }

        @Override public void onVisibilityAggregated(boolean visible) {
            super.onVisibilityAggregated(visible);
            updateWaveform(visible && isPlaying());
        }

        @Override protected void onDetachedFromWindow() {
            if (session != null) session.unregisterCallback(callback);
            waveform.stop();
            super.onDetachedFromWindow();
        }

        private boolean isPlaying() {
            return session == null || NowPlaying.isPlaying(session.getPlaybackState());
        }

        private void updateWaveform(boolean playing) {
            boolean animate = playing && isAttachedToWindow() && isShown();
            if (animate && !waveform.isRunning()) {
                waveform.start();
            } else if (!animate && waveform.isRunning()) {
                waveform.stop();
            }
        }
    }

    private static TextView text(Context context, CharSequence value, int size, int color) {
        return text(context, value, size, color, false);
    }

    private static TextView text(Context context, CharSequence value, int size, int color,
            boolean scrollOverflow) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setSingleLine();
        text.setEllipsize(scrollOverflow ? TextUtils.TruncateAt.MARQUEE : TextUtils.TruncateAt.END);
        if (scrollOverflow) {
            text.setHorizontalFadingEdgeEnabled(true);
            text.setFadingEdgeLength(dp(context, 6));
            text.setMarqueeRepeatLimit(-1);
            text.setSelected(true);
        }
        return text;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static final class PencilTile extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int battery;

        PencilTile(Context context, int battery) {
            super(context);
            this.battery = battery;
        }

        @Override protected void onDraw(Canvas canvas) {
            canvas.save();
            canvas.scale(getWidth() / 44f, getHeight() / 44f);
            paint.setColor(Color.BLACK);
            canvas.drawRoundRect(0, 0, 44, 44, 10, 10, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.4f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(0xff40504a);
            canvas.drawCircle(22, 16, 12.5f, paint);
            if (battery > 0 && battery <= 100) {
                paint.setColor(CHARGING_GREEN);
                canvas.drawArc(9.5f, 3.5f, 34.5f, 28.5f, -90, 3.6f * battery, false, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setColor(Color.WHITE);
            paint.setTextSize(11f);
            float batteryBaseline = 16 - (paint.ascent() + paint.descent()) / 2;
            canvas.drawText(battery >= 0 && battery <= 100 ? Integer.toString(battery) : "–",
                    22, batteryBaseline, paint);
            paint.setColor(0xffd0ded7);
            paint.setTextSize(10f);
            canvas.drawText("M-Pencil", 22, 40, paint);
            canvas.restore();
        }
    }
}
