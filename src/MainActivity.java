package local.droplet.poc;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import local.droplet.island.IslandNotification;
import rikka.shizuku.Shizuku;

public final class MainActivity extends Activity {
    private static final String PREFS = "droplet_preferences";
    private static final String NOTCH_ENABLED = "notch_enabled";
    private static final String TRACK_CHANGE_NOTIFICATIONS = "track_change_notifications";
    private static final String SAMPLE_TITLE = "M-Pencil";
    private static final String SAMPLE_MESSAGE = "Charging  ·  100%";

    private static final int BACKGROUND = 0xff0c111b;
    private static final int SURFACE = 0xff131b29;
    private static final int OUTLINE = 0xff2a3548;
    private static final int TEXT = 0xfff3f6fc;
    private static final int MUTED = 0xffa9b6cc;
    private static final int ACCENT = 0xff85adff;
    private static final int ACTIVE = 0xffa1ebc6;
    private static final int INK = 0xff111b2c;

    private static final int SHIZUKU_PERMISSION = 101;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable showOverlay = this::showDemoOverlay;
    private final BroadcastReceiver wifiChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            refreshWifiStatus();
        }
    };
    private final Shizuku.OnBinderReceivedListener shizukuConnected = this::refreshStatus;
    private final Shizuku.OnBinderDeadListener shizukuDisconnected = this::refreshStatus;
    private final Shizuku.OnRequestPermissionResultListener shizukuPermission = (request, result) -> {
        if (request == SHIZUKU_PERMISSION) refreshStatus();
    };
    private HuaweiPencilMenu huaweiMenu;
    private boolean changingHuaweiMenu;
    private FrameLayout previewStage, sampleCard;
    private LinearLayout sampleContent;
    private ValueAnimator islandPreview;
    private Button islandStyle, notchStyle, pencilButton, huaweiPencilButton, shizukuButton;
    private TextView pencilStatus, huaweiPencilStatus, gesturesStatus, mediaStatus, wifiStatus;
    private LinearLayout permissionBox;

    @Override public void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);
        huaweiMenu = new HuaweiPencilMenu(this, handler);
        buildDashboard();
        Shizuku.addBinderReceivedListener(shizukuConnected);
        Shizuku.addBinderDeadListener(shizukuDisconnected);
        Shizuku.addRequestPermissionResultListener(shizukuPermission);
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        buildDashboard();
    }

    private void buildDashboard() {
        boolean wide = getResources().getConfiguration().screenWidthDp >= 750;
        int margin = wide ? 36 : 20;
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BACKGROUND);
        setContentView(root);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setPadding(dp(margin), 0, dp(margin), 0);
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        FrameLayout shell = new FrameLayout(this);
        scroll.addView(shell, new ScrollView.LayoutParams(-1, -2));

        LinearLayout page = column();
        int contentWidth = Math.min(1040, getResources().getConfiguration().screenWidthDp - 2 * margin);
        page.setPadding(0, dp(wide ? 46 : 28), 0, dp(28));
        shell.addView(page, new FrameLayout.LayoutParams(dp(contentWidth), -2,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        LinearLayout brand = new LinearLayout(this);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark = icon(R.mipmap.ic_launcher);
        mark.setBackground(shape(0xff2863da, 0, 13));
        mark.setClipToOutline(true);
        brand.addView(mark, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout.LayoutParams heading = new LinearLayout.LayoutParams(-2, -2);
        heading.setMarginStart(dp(14));
        brand.addView(label(getString(R.string.app_name), wide ? 44 : 38, TEXT, true), heading);
        page.addView(brand, new LinearLayout.LayoutParams(-1, -2));

        add(page, label("Choose what appears at the top of your screen.", 16, MUTED, false), 9);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        add(page, layout, wide ? 32 : 26);
        LinearLayout preview = buildPreview();
        LinearLayout features = column();
        features.addView(buildFeatures());
        add(features, buildPermissions(), 16);
        if (wide) {
            layout.addView(preview, new LinearLayout.LayoutParams(0, -2, 1.12f));
            LinearLayout.LayoutParams featureLayout = new LinearLayout.LayoutParams(0, -2, 1f);
            featureLayout.setMarginStart(dp(24));
            layout.addView(features, featureLayout);
        } else {
            layout.addView(preview, new LinearLayout.LayoutParams(-1, -2));
            add(layout, features, 22);
        }
        refreshStyle();
        refreshStatus();
    }

    private LinearLayout buildPreview() {
        LinearLayout card = card();
        card.setPadding(dp(20), dp(18), dp(20), dp(20));

        card.addView(label("Dock style", 22, TEXT, true));
        LinearLayout styleControl = new LinearLayout(this);
        styleControl.setPadding(dp(4), dp(4), dp(4), dp(4));
        styleControl.setBackground(shape(BACKGROUND, OUTLINE, 15));
        islandStyle = button("Island", BACKGROUND, 0, MUTED, 11);
        notchStyle = button("Notch", BACKGROUND, 0, MUTED, 11);
        islandStyle.setOnClickListener(view -> selectStyle(IslandNotification.Style.ISLAND));
        notchStyle.setOnClickListener(view -> selectStyle(IslandNotification.Style.NOTCH));
        styleControl.addView(islandStyle, new LinearLayout.LayoutParams(0, -2, 1));
        styleControl.addView(notchStyle, new LinearLayout.LayoutParams(0, -2, 1));
        add(card, styleControl, 15);

        previewStage = new FrameLayout(this);
        GradientDrawable stage = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff273a63, 0xff192943, 0xff111c2f});
        stage.setCornerRadius(dp(17));
        stage.setStroke(dp(1), 0xff3d5684);
        previewStage.setBackground(stage);
        previewStage.setClipToOutline(true);
        LinearLayout.LayoutParams stageLayout = new LinearLayout.LayoutParams(-1, dp(184));
        stageLayout.topMargin = dp(14);
        card.addView(previewStage, stageLayout);

        Button play = button("Play preview", ACCENT, 0, INK, 13);
        play.setOnClickListener(view -> playPreview());
        add(card, play, 15);
        Button home = button("Try on Home screen", SURFACE, OUTLINE, TEXT, 13);
        home.setOnClickListener(view -> tryHomePreview());
        add(card, home, 8);
        return card;
    }

    private LinearLayout buildFeatures() {
        LinearLayout card = card();
        card.setPadding(dp(20), dp(18), dp(20), dp(8));
        card.addView(label("Features", 22, TEXT, true));
        pencilButton = featureButton("Turn on", this::togglePencilMonitor);
        pencilStatus = addFeature(card, "NotiDock M-Pencil card", "Charging card when you attach the pen.",
                R.drawable.ic_pencil_monitor, 0xff253653, ACCENT, 15, pencilButton);

        if (HuaweiPencilMenu.enabled(this) != null) {
            huaweiPencilButton = featureButton("Turn off", this::toggleHuaweiPencilMenu);
            LinearLayout huaweiActions = column();
            huaweiActions.addView(huaweiPencilButton);
            Switch showAfterHuawei = featureSwitch("Show NotiDock card after Huawei popup");
            showAfterHuawei.setChecked(PencilWatchService.showsAfterHuawei(this));
            showAfterHuawei.setOnCheckedChangeListener((view, checked) ->
                    PencilWatchService.setShowsAfterHuawei(this, checked));
            huaweiActions.addView(showAfterHuawei, new LinearLayout.LayoutParams(-1, -2));
            huaweiPencilStatus = addFeature(card, "Huawei M-Pencil popup",
                    "System charging popup and M-Pencil Floating Menu.",
                    R.drawable.ic_pencil_monitor, 0xff253653, ACCENT, 0, huaweiActions);
        }

        gesturesStatus = addFeature(card, "Status bar gestures", "Swipe down from the center to open NotiDock.",
                R.drawable.ic_dock_gesture, 0xff223b39, ACTIVE, 0, null);

        Switch trackChanges = featureSwitch("Notify on song change when unpinned");
        trackChanges.setChecked(trackChangeNotifications(this));
        trackChanges.setOnCheckedChangeListener((view, checked) ->
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putBoolean(TRACK_CHANGE_NOTIFICATIONS, checked).apply());
        mediaStatus = addFeature(card, "Now Playing", "Show playback and media controls.",
                R.drawable.ic_dock_music, 0xff392e50, 0xffd6beff, 0, trackChanges);

        wifiStatus = addFeature(card, "Wi-Fi Direct", "Connection cards from AutoWiFi+.",
                R.drawable.ic_wifi_direct, 0xff223b43, 0xff8ddcec, 0, null);
        return card;
    }

    private LinearLayout buildPermissions() {
        permissionBox = card();
        permissionBox.setPadding(dp(20), dp(18), dp(20), dp(12));
        permissionBox.addView(label("Permissions", 22, TEXT, true));
        add(permissionBox, featureButton("Display over other apps", this::openOverlayPermission), 8);
        permissionBox.addView(featureButton("Accessibility settings",
                () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
        permissionBox.addView(featureButton("Notification access",
                () -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))));
        if (huaweiPencilButton != null) {
            shizukuButton = featureButton("Shizuku access", this::requestShizukuPermission);
            permissionBox.addView(shizukuButton);
        }
        return permissionBox;
    }

    private TextView addFeature(LinearLayout card, String title, String detail, int icon,
            int iconSurface, int tint, int top, View action) {
        if (top == 0) {
            View divider = new View(this);
            divider.setBackgroundColor(OUTLINE);
            card.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
        }
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.TOP);
        row.setPadding(0, dp(12), 0, dp(12));
        add(card, row, top);
        ImageView tile = icon(icon);
        tile.setBackground(shape(iconSurface, 0, 12));
        tile.setColorFilter(tint);
        tile.setPadding(dp(10), dp(10), dp(10), dp(10));
        row.addView(tile, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout copy = column();
        LinearLayout.LayoutParams copyLayout = new LinearLayout.LayoutParams(0, -2, 1);
        copyLayout.setMarginStart(dp(12));
        row.addView(copy, copyLayout);
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(label(title, 16, TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        TextView state = label("", 12, MUTED, true);
        state.setGravity(Gravity.CENTER_VERTICAL);
        state.setPadding(dp(8), dp(4), dp(8), dp(4));
        LinearLayout.LayoutParams stateLayout = new LinearLayout.LayoutParams(-2, -2);
        stateLayout.setMarginStart(dp(6));
        heading.addView(state, stateLayout);
        copy.addView(heading);
        add(copy, label(detail, 13, MUTED, false), 3);
        if (action != null) copy.addView(action, new LinearLayout.LayoutParams(
                action instanceof LinearLayout || action instanceof Switch ? -1 : -2, -2));
        return state;
    }

    private Button featureButton(String text, Runnable action) {
        Button button = button(text, SURFACE, 0, ACCENT, 8);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setPadding(0, 0, dp(8), 0);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private Switch featureSwitch(String text) {
        Switch control = new Switch(this);
        control.setText(text);
        control.setTextColor(TEXT);
        control.setTextSize(13);
        control.setMinHeight(dp(44));
        control.setSwitchPadding(dp(12));
        return control;
    }

    static boolean trackChangeNotifications(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(TRACK_CHANGE_NOTIFICATIONS, false);
    }

    static IslandNotification.Style selectedStyle(Context context) {
        boolean notch = context.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(NOTCH_ENABLED, false);
        return notch ? IslandNotification.Style.NOTCH : IslandNotification.Style.ISLAND;
    }

    private void selectStyle(IslandNotification.Style style) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(NOTCH_ENABLED, style == IslandNotification.Style.NOTCH).apply();
        refreshStyle();
        playPreview();
    }

    private void refreshStyle() {
        if (islandPreview != null) islandPreview.cancel();
        boolean notch = selectedStyle(this) == IslandNotification.Style.NOTCH;
        updateStyleButton(islandStyle, !notch);
        updateStyleButton(notchStyle, notch);
        previewStage.removeAllViews();
        FrameLayout screen = new FrameLayout(this);
        GradientDrawable wallpaper = new GradientDrawable(GradientDrawable.Orientation.TR_BL,
                new int[]{0xff446bae, 0xff243d73, 0xff152947});
        wallpaper.setCornerRadius(dp(22));
        wallpaper.setStroke(dp(1), 0xff7395c4);
        screen.setBackground(wallpaper);
        screen.setClipToOutline(true);
        FrameLayout.LayoutParams screenLayout = new FrameLayout.LayoutParams(
                dp(282), dp(320), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        screenLayout.topMargin = dp(27);
        previewStage.addView(screen, screenLayout);

        sampleCard = new FrameLayout(this);
        GradientDrawable black = shape(0xff05080d, 0, 100);
        if (notch) {
            float corner = dp(23);
            black.setCornerRadii(new float[]{0, 0, 0, 0, corner, corner, corner, corner});
        }
        sampleCard.setBackground(black);
        sampleCard.setClipToOutline(!notch);
        sampleCard.setElevation(dp(10));
        sampleContent = new LinearLayout(this);
        sampleContent.setGravity(Gravity.CENTER_VERTICAL);
        sampleContent.setPadding(dp(13), dp(9), dp(13), dp(9));
        ImageView artwork = icon(R.drawable.pen_widget_tip);
        sampleContent.addView(artwork, new LinearLayout.LayoutParams(dp(49), dp(37)));
        LinearLayout words = column();
        words.setPadding(dp(9), 0, 0, 0);
        words.addView(label(SAMPLE_TITLE, 14, TEXT, true));
        add(words, label(SAMPLE_MESSAGE, 12, ACTIVE, false), 3);
        sampleContent.addView(words);

        int width = dp(notch ? 226 : 205);
        sampleCard.addView(sampleContent, new FrameLayout.LayoutParams(width, -2, Gravity.CENTER));
        FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(width, -2,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        position.topMargin = dp(notch ? 0 : 20);
        screen.addView(sampleCard, position);
    }

    private void updateStyleButton(Button button, boolean selected) {
        button.setSelected(selected);
        button.setTextColor(selected ? INK : MUTED);
        button.setBackground(ripple(selected ? ACCENT : BACKGROUND, 0, 11));
    }

    private void playPreview() {
        sampleCard.animate().cancel();
        if (selectedStyle(this) == IslandNotification.Style.NOTCH) {
            sampleCard.setTranslationY(-dp(68));
            sampleCard.animate().translationY(0f).setDuration(300)
                    .setInterpolator(new DecelerateInterpolator(1.5f)).start();
        } else {
            if (islandPreview != null) islandPreview.cancel();
            islandPreview = ValueAnimator.ofInt(dp(55), dp(205));
            islandPreview.setDuration(280);
            islandPreview.setInterpolator(new DecelerateInterpolator(1.5f));
            islandPreview.addUpdateListener(frame -> {
                FrameLayout.LayoutParams size = (FrameLayout.LayoutParams) sampleCard.getLayoutParams();
                size.width = (int) frame.getAnimatedValue();
                sampleCard.setLayoutParams(size);
                sampleContent.setAlpha(Math.max(0f, (frame.getAnimatedFraction() - 0.45f) / 0.55f));
            });
            islandPreview.start();
        }
    }

    private void togglePencilMonitor() {
        if (PencilWatchService.isEnabled(this)) {
            PencilWatchService.setEnabled(this, false);
            PencilWatchService.syncMonitoring(this);
            StatusBarGestureService.pencilDetached();
            refreshStatus();
        } else if (!PencilMonitor.supportsAttachment(getContentResolver())) {
            Toast.makeText(this, "This device does not report M-Pencil attachment.", Toast.LENGTH_SHORT).show();
        } else if (Settings.canDrawOverlays(this)) {
            PencilWatchService.setEnabled(this, true);
            PencilWatchService.syncMonitoring(this);
            refreshStatus();
        } else {
            showPermissionBox("Allow display over other apps first.");
        }
    }

    private void toggleHuaweiPencilMenu() {
        Boolean enabled = HuaweiPencilMenu.enabled(this);
        if (enabled == null || changingHuaweiMenu) {
            return;
        }
        if (!HuaweiPencilMenu.hasPermission()) {
            showPermissionBox("Grant Shizuku access first.");
            return;
        }
        changingHuaweiMenu = true;
        refreshStatus();
        huaweiMenu.setEnabled(!enabled, success -> {
            changingHuaweiMenu = false;
            PencilWatchService.syncMonitoring(this);
            refreshStatus();
            if (!success) {
                Toast.makeText(this, "Could not change the Huawei popup. Check Shizuku and try again.",
                        Toast.LENGTH_LONG).show();
            }
        });
    }

    private void requestShizukuPermission() {
        try {
            if (!Shizuku.pingBinder()) {
                Intent launch = getPackageManager().getLaunchIntentForPackage(HuaweiPencilMenu.SHIZUKU_PACKAGE);
                if (launch != null) {
                    startActivity(launch);
                } else {
                    Toast.makeText(this, "Install and start Shizuku first.", Toast.LENGTH_LONG).show();
                }
            } else if (!Shizuku.isPreV11() && !Shizuku.shouldShowRequestPermissionRationale()) {
                Shizuku.requestPermission(SHIZUKU_PERMISSION);
            } else {
                Toast.makeText(this, "Allow NotiDock from Shizuku’s authorized applications.",
                        Toast.LENGTH_LONG).show();
            }
        } catch (RuntimeException unavailable) {
            Toast.makeText(this, "Shizuku is unavailable. Start it and try again.", Toast.LENGTH_LONG).show();
        }
    }

    private void showPermissionBox(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        permissionBox.requestRectangleOnScreen(new Rect(0, 0, permissionBox.getWidth(),
                permissionBox.getHeight()), false);
    }

    private void openOverlayPermission() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (android.content.ActivityNotFoundException unavailable) {
            Toast.makeText(this, "Overlay settings are unavailable on this device.", Toast.LENGTH_SHORT).show();
        }
    }

    private void tryHomePreview() {
        if (!Settings.canDrawOverlays(this)) {
            showPermissionBox("Allow display over other apps first.");
            return;
        }
        handler.removeCallbacks(showOverlay);
        Intent home = new Intent(Intent.ACTION_MAIN);
        home.addCategory(Intent.CATEGORY_HOME);
        home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(home);
        handler.postDelayed(showOverlay, 500);
    }

    @Override protected void onStart() {
        super.onStart();
        WifiDirectStatus.registerChanges(this, wifiChanges, handler);
    }

    @Override protected void onResume() {
        super.onResume();
        PencilWatchService.syncMonitoring(this);
        refreshStatus();
    }

    @Override protected void onStop() {
        unregisterReceiver(wifiChanges);
        super.onStop();
    }

    @Override protected void onDestroy() {
        Shizuku.removeBinderReceivedListener(shizukuConnected);
        Shizuku.removeBinderDeadListener(shizukuDisconnected);
        Shizuku.removeRequestPermissionResultListener(shizukuPermission);
        huaweiMenu.cancel();
        handler.removeCallbacksAndMessages(null);
        if (islandPreview != null) islandPreview.cancel();
        super.onDestroy();
    }

    private void showDemoOverlay() {
        IslandNotification.showStatusOverlay(this, getDrawable(R.drawable.pen_widget_tip),
                SAMPLE_TITLE, SAMPLE_MESSAGE, getDrawable(R.drawable.ic_pencil_monitor), selectedStyle(this));
    }

    private void refreshStatus() {
        boolean pencilOn = PencilWatchService.isEnabled(this);
        pencilButton.setText(pencilOn ? "Turn off" : "Turn on");
        if (pencilOn && !Settings.canDrawOverlays(this)) {
            setStatus(pencilStatus, "Needs access", false);
        } else {
            setStatus(pencilStatus, pencilOn ? "On" : "Off", pencilOn);
        }
        if (huaweiPencilButton != null) {
            Boolean enabled = HuaweiPencilMenu.enabled(this);
            boolean popupOn = Boolean.TRUE.equals(enabled);
            huaweiPencilButton.setText(changingHuaweiMenu ? "Updating…" : popupOn ? "Turn off" : "Turn on");
            huaweiPencilButton.setEnabled(enabled != null && !changingHuaweiMenu);
            setStatus(huaweiPencilStatus, enabled == null ? "Unavailable" : popupOn ? "On" : "Off", popupOn);
            boolean allowed = HuaweiPencilMenu.hasPermission();
            shizukuButton.setText(allowed ? "Shizuku access granted"
                    : Shizuku.pingBinder() ? "Grant Shizuku access" : "Open Shizuku");
            shizukuButton.setEnabled(!allowed);
        }
        boolean gesturesOn = serviceEnabled(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                StatusBarGestureService.class);
        setStatus(gesturesStatus, gesturesOn ? "Enabled" : "Off", gesturesOn);
        boolean mediaOn = serviceEnabled("enabled_notification_listeners", NowPlaying.class);
        setStatus(mediaStatus, mediaOn ? "Allowed" : "Off", mediaOn);
        refreshWifiStatus();
    }

    private boolean serviceEnabled(String setting, Class<?> service) {
        String services = Settings.Secure.getString(getContentResolver(), setting);
        if (TextUtils.isEmpty(services)) return false;
        ComponentName expected = new ComponentName(this, service);
        for (String value : services.split(":")) {
            if (expected.equals(ComponentName.unflattenFromString(value))) return true;
        }
        return false;
    }

    private void refreshWifiStatus() {
        boolean wifiConnected = WifiDirectStatus.current(this) != null;
        String state = wifiConnected ? "Connected" : "Disconnected";
        try {
            getPackageManager().getApplicationInfo(WifiDirectStatus.PACKAGE, 0);
        } catch (PackageManager.NameNotFoundException unavailable) {
            state = "Not installed";
        }
        setStatus(wifiStatus, state, wifiConnected);
    }

    private void setStatus(TextView view, String text, boolean active) {
        view.setText(text);
        view.setTextColor(active ? ACTIVE : MUTED);
        view.setBackground(shape(active ? 0xff1c3834 : 0xff232e40, 0, 9));
    }

    private LinearLayout card() {
        LinearLayout view = column();
        view.setBackground(shape(SURFACE, OUTLINE, 22));
        return view;
    }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private TextView label(String text, int size, int color, boolean strong) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setTypeface(Typeface.create(strong ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return view;
    }

    private ImageView icon(int resource) {
        ImageView view = new ImageView(this);
        view.setImageResource(resource);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    private Button button(String text, int fill, int stroke, int color, int radius) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextColor(color);
        button.setTextSize(14);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setMinWidth(0);
        button.setPadding(dp(12), dp(6), dp(12), dp(6));
        button.setStateListAnimator(null);
        button.setBackground(ripple(fill, stroke, radius));
        return button;
    }

    private RippleDrawable ripple(int fill, int stroke, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x337ab1ff),
                shape(fill, stroke, radius), shape(Color.WHITE, 0, radius));
    }

    private GradientDrawable shape(int fill, int stroke, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radius));
        if (stroke != 0) drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private void add(LinearLayout parent, View child, int topMargin) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(topMargin);
        parent.addView(child, layout);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
