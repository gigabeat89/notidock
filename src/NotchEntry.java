package local.droplet.poc;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.text.TextUtils;

final class NotchEntry {
    static final String PENCIL = "m-pencil";

    final String key;
    final NowPlaying.Snapshot media;
    private final int battery;
    private final boolean pencil;
    private final Drawable art;
    private final CharSequence title;
    private final CharSequence message;
    private final Drawable statusIcon;
    boolean expanded;

    NotchEntry(NowPlaying.Snapshot media) {
        this.media = media;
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
        this(PENCIL, null, "M-Pencil", battery >= 0 && battery <= 100
                ? "Charging  ·  " + battery + "%" : "Attached to the tablet", null, battery);
    }

    NotchEntry(String key, Drawable art, CharSequence title, CharSequence message, Drawable statusIcon) {
        this(key, art, title, message, statusIcon, -1);
    }

    private NotchEntry(String key, Drawable art, CharSequence title, CharSequence message,
            Drawable statusIcon, int battery) {
        this.key = key;
        this.art = art;
        this.title = title;
        this.message = message;
        this.statusIcon = statusIcon;
        this.battery = battery;
        pencil = PENCIL.equals(key);
        media = null;
    }

    boolean canExpand() {
        return media != null && media.track != null;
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
        LinearLayout row = new LinearLayout(context);
        row.setPadding(dp(context, 18), 0, dp(context, 18), 0);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(context);
        if (pencil || art == null) {
            icon.setImageResource(pencil ? R.drawable.pen_widget_tip : R.drawable.ic_now_playing);
        } else {
            icon.setImageDrawable(art);
        }
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        row.addView(icon, new LinearLayout.LayoutParams(dp(context, pencil ? 100 : 38), dp(context, 40)));

        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setGravity(pencil ? Gravity.END : Gravity.START);
        LinearLayout.LayoutParams labelLayout = new LinearLayout.LayoutParams(0, -2, 1f);
        labelLayout.leftMargin = dp(context, 10);
        row.addView(labels, labelLayout);
        labels.addView(text(context, label(), 14, Color.WHITE));
        TextView detail = text(context, media == null ? message : media.summary().detail,
                12, pencil ? 0xff54df91 : 0xffbdc9cf);
        Drawable marker = statusIcon;
        if (pencil && battery >= 0 && battery <= 100) {
            marker = context.getDrawable(R.drawable.ic_pencil_monitor).mutate();
            marker.setTint(0xff54df91);
        }
        if (marker != null) {
            int size = dp(context, 14);
            marker.setBounds(0, 0, size, size);
            detail.setCompoundDrawablesRelative(marker, null, null, null);
            detail.setCompoundDrawablePadding(dp(context, 4));
        }
        labels.addView(detail);
        stack.addView(row, new LinearLayout.LayoutParams(-1, dp(context, height())));
    }

    View chip(Context context) {
        if (pencil) {
            return new PencilTile(context, battery);
        }
        ImageView icon = new ImageView(context);
        Drawable drawable;
        try {
            drawable = context.getPackageManager().getApplicationIcon(key);
        } catch (PackageManager.NameNotFoundException unavailable) {
            drawable = context.getDrawable(R.drawable.ic_now_playing);
        }
        icon.setImageDrawable(drawable);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int padding = dp(context, 5);
        icon.setPadding(padding, padding, padding, padding);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xff17191b);
        background.setCornerRadius(dp(context, 11));
        icon.setBackground(background);
        return icon;
    }

    private static TextView text(Context context, CharSequence value, int size, int color) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setSingleLine();
        text.setEllipsize(TextUtils.TruncateAt.END);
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
            canvas.drawOval(8, 2, 36, 30, paint);
            if (battery > 0 && battery <= 100) {
                paint.setColor(0xffa9f0ca);
                canvas.drawArc(8, 2, 36, 30, -90, 3.6f * battery, false, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setColor(Color.WHITE);
            paint.setTextSize(10f);
            canvas.drawText(battery >= 0 && battery <= 100 ? Integer.toString(battery) : "–", 22, 19.5f, paint);
            paint.setColor(0xffd0ded7);
            paint.setTextSize(9.5f);
            canvas.drawText("M-Pencil", 22, 41, paint);
            canvas.restore();
        }
    }
}
