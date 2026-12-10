package local.droplet.poc;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import local.droplet.island.IslandNotification;

public final class MainActivity extends Activity {
    private static final String SAMPLE_TITLE = "YouTube Music";
    private static final String SAMPLE_MESSAGE = "Now playing  ·  Sample track";
    private static final String PREFS = "droplet_preferences";
    private static final String NOTCH_ENABLED = "notch_enabled";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable showOverlay = this::showDemoOverlay;
    private boolean awaitingOverlayPermission;
    private Button pencilButton;

    @Override
    public void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().setNavigationBarColor(0xffedf4f2);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xffedf4f2);
        setContentView(root);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(28), dp(28), dp(28), dp(24));
        panel.setBackground(shape(0xfffafcfb, 0xffd3e1dc, 22));
        FrameLayout.LayoutParams panelLayout = new FrameLayout.LayoutParams(
                Math.min(dp(460), getResources().getDisplayMetrics().widthPixels - dp(40)),
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        root.addView(panel, panelLayout);

        TextView heading = new TextView(this);
        heading.setText("Droplet PoC");
        heading.setTextSize(30);
        heading.setTextColor(0xff162a24);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        panel.addView(heading);

        TextView description = new TextView(this);
        description.setText("Tap to preview a sample notification from the top edge.");
        description.setTextSize(15);
        description.setTextColor(0xff4c635b);
        addRow(panel, description, 6, LinearLayout.LayoutParams.WRAP_CONTENT);

        Button style = button(styleLabel(), 0xfffafcfb, 0xffb8cdc5, 0xff174539);
        style.setOnClickListener(view -> {
            boolean switchToNotch = selectedStyle(this) == IslandNotification.Style.ISLAND;
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(NOTCH_ENABLED, switchToNotch).apply();
            style.setText(styleLabel());
            showInApp(root);
        });
        addRow(panel, style, 22, dp(48));

        Button replay = button("Replay animation", 0xff174539, 0xff174539, Color.WHITE);
        replay.setOnClickListener(view -> showInApp(root));
        addRow(panel, replay, 10, dp(48));

        Button outside = button("Try over the Home screen", 0xfffafcfb, 0xffb8cdc5, 0xff174539);
        outside.setOnClickListener(view -> requestOverlayPreview());
        addRow(panel, outside, 10, dp(48));

        pencilButton = button("Watch M-Pencil", 0xfffafcfb, 0xffb8cdc5, 0xff174539);
        pencilButton.setOnClickListener(view -> togglePencilMonitor());
        addRow(panel, pencilButton, 10, dp(48));

        Button gestures = button("Status bar gestures", 0xfffafcfb, 0xffb8cdc5, 0xff174539);
        gestures.setOnClickListener(view -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        addRow(panel, gestures, 10, dp(48));

        Button media = button("Now Playing access", 0xfffafcfb, 0xffb8cdc5, 0xff174539);
        media.setOnClickListener(view -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        addRow(panel, media, 10, dp(48));

        root.post(() -> showInApp(root));
    }

    static IslandNotification.Style selectedStyle(Context context) {
        boolean notch = context.getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean(NOTCH_ENABLED, false);
        return notch ? IslandNotification.Style.NOTCH : IslandNotification.Style.ISLAND;
    }

    private String styleLabel() {
        return selectedStyle(this) == IslandNotification.Style.NOTCH ? "Style: Notch" : "Style: Island";
    }

    private void togglePencilMonitor() {
        Intent service = new Intent(this, PencilWatchService.class);
        if (PencilWatchService.isWatching()) {
            stopService(service);
            pencilButton.setText("Watch M-Pencil");
        } else if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Enable overlay access using the Home screen preview first.",
                    Toast.LENGTH_SHORT).show();
        } else if (!PencilMonitor.supportsAttachment(getContentResolver())) {
            Toast.makeText(this, "This device did not expose the M-Pencil attachment state.",
                    Toast.LENGTH_SHORT).show();
        } else {
            startForegroundService(service);
            pencilButton.setText("Stop watching M-Pencil");
        }
    }

    private void showInApp(FrameLayout root) {
        IslandNotification.show(root, getDrawable(R.drawable.sample_play), SAMPLE_TITLE, SAMPLE_MESSAGE,
                selectedStyle(this));
    }

    private void requestOverlayPreview() {
        if (Settings.canDrawOverlays(this)) {
            previewOutsideApp();
            return;
        }
        awaitingOverlayPermission = true;
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (android.content.ActivityNotFoundException error) {
            awaitingOverlayPermission = false;
            android.widget.Toast.makeText(this, "Overlay settings are unavailable on this device.",
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        pencilButton.setText(PencilWatchService.isWatching()
                ? "Stop watching M-Pencil" : "Watch M-Pencil");
        if (awaitingOverlayPermission) {
            awaitingOverlayPermission = false;
            if (Settings.canDrawOverlays(this)) {
                previewOutsideApp();
            }
        }
    }

    private void previewOutsideApp() {
        handler.removeCallbacks(showOverlay);
        // A root launcher activity may have been opened from Recents, so explicitly go Home.
        Intent home = new Intent(Intent.ACTION_MAIN);
        home.addCategory(Intent.CATEGORY_HOME);
        home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(home);
        handler.postDelayed(showOverlay, 500);
    }

    private void showDemoOverlay() {
        IslandNotification.showOverlay(this, getDrawable(R.drawable.sample_play),
                SAMPLE_TITLE, SAMPLE_MESSAGE, selectedStyle(this));
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(showOverlay);
        super.onDestroy();
    }

    private Button button(String label, int fill, int stroke, int textColor) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(textColor);
        button.setStateListAnimator(null);
        button.setElevation(0f);
        button.setTranslationZ(0f);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3390bba7),
                shape(fill, stroke, 11), null));
        return button;
    }

    private GradientDrawable shape(int fill, int stroke, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radiusDp));
        shape.setStroke(dp(1), stroke);
        return shape;
    }

    private void addRow(LinearLayout panel, View view, int marginTop, int height) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, height);
        layout.topMargin = dp(marginTop);
        panel.addView(view, layout);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
