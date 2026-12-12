package local.droplet.island;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

/** A short-lived notification card. Call from the main thread. */
public final class IslandNotification {
    public enum Style {
        ISLAND(7), NOTCH(0);

        private final int topOffsetDp;

        Style(int topOffsetDp) {
            this.topOffsetDp = topOffsetDp;
        }

        public int topOffsetDp() {
            return topOffsetDp;
        }
    }

    private static final Object IN_APP_TAG = new Object();
    private static final Object STATUS_PANEL_TAG = new Object();
    private static Runnable dismissOverlay;
    private static NotchReceiver notchReceiver;

    public interface NotchReceiver {
        boolean offer(Context context, Drawable icon, CharSequence title,
                CharSequence message, Drawable statusIcon);
    }

    /** Lets the host receive Notch overlays while its own Notch is open. */
    public static void setNotchReceiver(NotchReceiver receiver) {
        notchReceiver = receiver;
    }

    private IslandNotification() {}

    /**
     * Shows the card at the top of an attached root. The root should start below
     * any system insets the host wants to respect. Replaces the card in that root.
     */
    public static void show(FrameLayout root, Drawable icon, CharSequence title, CharSequence message) {
        show(root, icon, title, message, Style.ISLAND);
    }

    public static void show(FrameLayout root, Drawable icon, CharSequence title, CharSequence message,
            Style style) {
        View previous = root.findViewWithTag(IN_APP_TAG);
        if (previous != null) {
            root.removeView(previous);
        }

        Context context = root.getContext();
        IslandCard card = new IslandCard(context, icon, title, message, style, false, null);
        card.setTag(IN_APP_TAG);
        FrameLayout.LayoutParams layout = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(context, IslandCard.HEIGHT_DP), Gravity.TOP);
        layout.topMargin = topOffset(context, style);
        root.addView(card, layout);
        card.play(() -> root.removeView(card));
    }

    /**
     * Shows a tappable card over the current screen. The host declares and requests
     * SYSTEM_ALERT_WINDOW. Returns false if permission is missing or the window is rejected.
     */
    public static boolean showOverlay(
            Context context, Drawable icon, CharSequence title, CharSequence message) {
        return showOverlay(context, icon, title, message, Style.ISLAND);
    }

    public static boolean showOverlay(Context context, Drawable icon, CharSequence title,
            CharSequence message, Style style) {
        return showOverlay(context, icon, title, message, style, false, null);
    }

    /** Shows a preview overlay with a scrolling message, size percentage and top offset in dp. */
    public static boolean showOverlay(Context context, Drawable icon, CharSequence title,
            CharSequence message, Style style, int sizePercent, int topOffsetDp) {
        return showOverlay(context, icon, title, message, style, false, null, sizePercent, topOffsetDp, true);
    }

    /** Shows a wider leading image and right-aligned status text with an optional icon. */
    public static boolean showStatusOverlay(Context context, Drawable artwork, CharSequence title,
            CharSequence message, Drawable statusIcon) {
        return showStatusOverlay(context, artwork, title, message, statusIcon, Style.ISLAND);
    }

    public static boolean showStatusOverlay(Context context, Drawable artwork, CharSequence title,
            CharSequence message, Drawable statusIcon, Style style) {
        return showOverlay(context, artwork, title, message, style, true, statusIcon);
    }

    /** Reveals a panel that stays in the host until it is removed by the host. */
    public static void showStatusPanel(FrameLayout root, Drawable artwork, CharSequence title,
            CharSequence message, Drawable statusIcon, Style style) {
        addStatusPanel(root, artwork, title, message, statusIcon, style, false).reveal();
    }

    public static void showMediaPanel(FrameLayout root, Drawable artwork, CharSequence title,
            CharSequence message, Drawable waveform, Style style, boolean handoff) {
        IslandCard card = addStatusPanel(root, artwork, title, message, waveform, style, true);
        if (handoff && style == Style.NOTCH) {
            card.arriveFromBelow();
        } else {
            card.reveal();
        }
    }

    private static IslandCard addStatusPanel(FrameLayout root, Drawable artwork, CharSequence title,
            CharSequence message, Drawable statusIcon, Style style, boolean trailingStatus) {
        Context context = root.getContext();
        root.removeAllViews();
        IslandCard card = new IslandCard(context, artwork, title, message, style, true, statusIcon);
        card.setTag(STATUS_PANEL_TAG);
        if (trailingStatus) {
            card.setTrailingStatus();
        }
        FrameLayout.LayoutParams layout = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(context, IslandCard.HEIGHT_DP), Gravity.TOP);
        layout.topMargin = topOffset(context, style);
        root.addView(card, layout);
        return card;
    }

    /** Animates the panel away, then lets the host remove its container. */
    public static void hideStatusPanel(FrameLayout root, Runnable onEnd) {
        IslandCard card = root.findViewWithTag(STATUS_PANEL_TAG);
        if (card == null) {
            onEnd.run();
        } else {
            card.conceal(onEnd);
        }
    }

    private static boolean showOverlay(Context context, Drawable icon, CharSequence title,
            CharSequence message, Style style, boolean statusLayout, Drawable statusIcon) {
        return showOverlay(context, icon, title, message, style, statusLayout, statusIcon,
                100, style.topOffsetDp(), false);
    }

    private static boolean showOverlay(Context context, Drawable icon, CharSequence title,
            CharSequence message, Style style, boolean statusLayout, Drawable statusIcon,
            int sizePercent, int topOffsetDp, boolean scrollMessage) {
        if (style == Style.NOTCH && notchReceiver != null
                && notchReceiver.offer(context, icon, title, message, statusIcon)) {
            return true;
        }
        Context app = context.getApplicationContext();
        if (!Settings.canDrawOverlays(app)) {
            return false;
        }
        if (dismissOverlay != null) {
            dismissOverlay.run();
        }

        WindowManager manager = app.getSystemService(WindowManager.class);
        Context cardContext = app;
        if (sizePercent != 100) {
            Configuration configuration = new Configuration();
            configuration.densityDpi = Math.round(app.getResources().getConfiguration().densityDpi
                    * sizePercent / 100f);
            cardContext = app.createConfigurationContext(configuration);
        }
        IslandCard card = new IslandCard(cardContext, icon, title, message, style, statusLayout, statusIcon);
        if (scrollMessage) card.enableMessageScroll();
        View window = card;
        if (style == Style.NOTCH) {
            FrameLayout frame = new FrameLayout(app);
            frame.addView(card, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            window = frame;
        }
        View overlayWindow = window;
        WindowManager.LayoutParams layout = new WindowManager.LayoutParams(
                Math.min(dp(cardContext, IslandCard.WIDTH_DP), app.getResources().getDisplayMetrics().widthPixels),
                dp(cardContext, IslandCard.HEIGHT_DP), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        layout.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        layout.y = dp(app, topOffsetDp);
        if (Build.VERSION.SDK_INT >= 30) {
            layout.setFitInsetsTypes(0);
        }

        try {
            manager.addView(overlayWindow, layout);
        } catch (WindowManager.BadTokenException | WindowManager.InvalidDisplayException
                 | SecurityException error) {
            return false;
        }
        dismissOverlay = () -> {
            dismissOverlay = null;
            manager.removeViewImmediate(overlayWindow);
        };
        card.setContentDescription("Dismiss notification. " + card.getContentDescription());
        card.setOnClickListener(view -> dismissOverlay.run());
        card.play(dismissOverlay);
        return true;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static int topOffset(Context context, Style style) {
        return dp(context, style.topOffsetDp());
    }
}
