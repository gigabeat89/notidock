package local.droplet.poc;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import local.droplet.island.IslandNotification;
import rikka.shizuku.Shizuku;

public final class MainActivity extends Activity {
    private static final String PREFS = "droplet_preferences";
    private static final String NOTCH_ENABLED = "notch_enabled";
    private static final String TRACK_CHANGE_NOTIFICATIONS = "track_change_notifications";
    private static final String APP_BANNERS = "app_banners";
    private static final String SUPPORT_EMAIL = "gigabeat.is@gmail.com";

    private static final int SHIZUKU_PERMISSION = 101;

    private static final String SHIZUKU_START_COMMAND =
            "p=$(pm path moe.shizuku.privileged.api | head -n 1); p=${p#package:}; "
                    + "\"${p%/*}/lib/arm64/libshizuku.so\"";

    private final ExecutorService updateWorker = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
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
    private boolean changingHeadsUp;
    private FrameLayout previewStage, sampleCard;
    private ValueAnimator previewMotion;
    private float previewIslandAmount;
    private Appearance.Palette colors;
    private Button islandStyle, notchStyle;
    private Switch huaweiSwitch, appSwitch, trackSwitch;
    private TextView gesturesStatus, mediaStatus, overlayStatus, batteryStatus, shizukuStatus, huaweiStatus, wifiStatus;
    private LinearLayout permissionBox;
    private ScrollView settingsScroll;
    private boolean updatingControls;
    private boolean settingsOpen;
    private String installedVersion;
    private Button updateButton, releasesButton;
    private TextView updateStatus;
    private boolean checkingUpdates;
    private int updateMessage;
    private UpdateChecker.Release availableUpdate;

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(Appearance.localize(base));
    }

    @Override public void onCreate(Bundle savedState) {
        boolean dark = Appearance.isDark(this);
        setTheme(dark ? R.style.AppThemeDark : R.style.AppTheme);
        super.onCreate(savedState);
        colors = new Appearance.Palette(dark);
        getWindow().setStatusBarColor(colors.rail);
        getWindow().setNavigationBarColor(colors.background);
        huaweiMenu = new HuaweiPencilMenu(this, handler);
        try {
            installedVersion = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException impossible) {
            installedVersion = null;
        }
        settingsOpen = savedState != null && savedState.getBoolean("settings_open");
        buildDashboard();
        if (savedState != null) restoreScroll(savedState.getInt("settings_scroll"));
        Shizuku.addBinderReceivedListener(shizukuConnected);
        Shizuku.addBinderDeadListener(shizukuDisconnected);
        Shizuku.addRequestPermissionResultListener(shizukuPermission);
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        int position = settingsScroll.getScrollY();
        buildDashboard();
        restoreScroll(position);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("settings_open", settingsOpen);
        state.putInt("settings_scroll", settingsScroll.getScrollY());
    }

    @Override public void onBackPressed() {
        if (settingsOpen) openPage(false);
        else super.onBackPressed();
    }

    private void openPage(boolean showSettings) {
        settingsOpen = showSettings;
        buildDashboard();
    }

    private void restoreScroll(int y) {
        ScrollView scroll = settingsScroll;
        scroll.post(() -> scroll.scrollTo(0, y));
    }

    private void buildDashboard() {
        if (previewMotion != null) previewMotion.cancel();
        previewMotion = null;
        sampleCard = null;
        appSwitch = null;
        trackSwitch = null;
        huaweiSwitch = null;
        shizukuStatus = null;
        wifiStatus = null;
        updateButton = null;
        boolean wide = getResources().getConfiguration().screenWidthDp >= 750;
        int margin = wide ? 28 : 18;
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(colors.background);
        setContentView(root);

        ScrollView scroll = new ScrollView(this);
        settingsScroll = scroll;
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setPadding(dp(margin), 0, dp(margin), 0);
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        FrameLayout shell = new FrameLayout(this);
        scroll.addView(shell, new ScrollView.LayoutParams(-1, -2));

        LinearLayout page = column();
        int maxWidth = settingsOpen ? 780 : 940;
        int contentWidth = Math.min(maxWidth, getResources().getConfiguration().screenWidthDp - 2 * margin);
        page.setPadding(0, dp(wide ? 26 : 20), 0, dp(28));
        shell.addView(page, new FrameLayout.LayoutParams(dp(contentWidth), -2,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        if (settingsOpen) buildSettingsPage(page);
        else buildHomePage(page, wide);
        refreshStatus();
    }

    private void buildHomePage(LinearLayout page, boolean wide) {
        LinearLayout brand = new LinearLayout(this);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark = icon(R.mipmap.ic_launcher);
        mark.setBackground(shape(0xff2863da, 0, 13));
        mark.setClipToOutline(true);
        brand.addView(mark, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView name = label(getString(R.string.app_name), 25, colors.text, true);
        name.setAccessibilityHeading(true);
        LinearLayout.LayoutParams heading = new LinearLayout.LayoutParams(0, -2, 1);
        heading.setMarginStart(dp(14));
        brand.addView(name, heading);
        brand.addView(iconAction(R.drawable.ic_settings, R.string.settings, () -> openPage(true)),
                new LinearLayout.LayoutParams(dp(48), dp(48)));
        page.addView(brand);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        add(page, layout, 20);
        LinearLayout preview = buildPreview();
        LinearLayout notifications = buildNotifications();
        LinearLayout advanced = buildAdvancedSettings();
        LinearLayout permissions = buildPermissions();
        if (wide) {
            LinearLayout left = column();
            left.addView(notifications);
            add(left, advanced, 14);
            LinearLayout right = column();
            right.addView(preview);
            add(right, permissions, 14);
            layout.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0, -2, 1);
            rightParams.setMarginStart(dp(18));
            layout.addView(right, rightParams);
        } else {
            layout.addView(preview, new LinearLayout.LayoutParams(-1, -2));
            add(layout, permissions, 14);
            add(layout, notifications, 14);
            add(layout, advanced, 14);
        }
        refreshStyle();
    }

    private void buildSettingsPage(LinearLayout page) {
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(iconAction(R.drawable.ic_back, R.string.back, () -> openPage(false)),
                new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView title = label(getString(R.string.settings), 23, colors.text, true);
        title.setAccessibilityHeading(true);
        LinearLayout.LayoutParams heading = new LinearLayout.LayoutParams(-2, -2);
        heading.setMarginStart(dp(12));
        header.addView(title, heading);
        page.addView(header);

        add(page, buildUpdateCard(), 14);
        add(page, buildAppearance(), 14);
        add(page, buildAbout(), 14);
    }

    private ImageButton iconAction(int drawable, int title, Runnable action) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(drawable);
        button.setColorFilter(colors.accent);
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.setContentDescription(getString(title));
        button.setTooltipText(getString(title));
        button.setPadding(dp(13), dp(13), dp(13), dp(13));
        button.setBackground(ripple(colors.accentWash, 0, 14));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private LinearLayout buildPreview() {
        LinearLayout card = card();
        card.addView(sectionTitle(R.string.dock_style));
        LinearLayout styleControl = new LinearLayout(this);
        styleControl.setPadding(dp(4), dp(4), dp(4), dp(4));
        styleControl.setBackground(shape(colors.background, colors.border, 15));
        islandStyle = button("Island", colors.background, 0, colors.muted, 11);
        notchStyle = button("Notch", colors.background, 0, colors.muted, 11);
        islandStyle.setOnClickListener(view -> selectStyle(IslandNotification.Style.ISLAND));
        notchStyle.setOnClickListener(view -> selectStyle(IslandNotification.Style.NOTCH));
        styleControl.addView(islandStyle, new LinearLayout.LayoutParams(0, -2, 1));
        styleControl.addView(notchStyle, new LinearLayout.LayoutParams(0, -2, 1));
        add(card, styleControl, 15);

        previewStage = new FrameLayout(this);
        GradientDrawable stage = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{colors.accentWash, colors.rail});
        stage.setCornerRadius(dp(17));
        stage.setStroke(dp(1), colors.border);
        previewStage.setBackground(stage);
        previewStage.setClipToOutline(true);
        LinearLayout.LayoutParams stageLayout = new LinearLayout.LayoutParams(-1, dp(114));
        stageLayout.topMargin = dp(14);
        card.addView(previewStage, stageLayout);

        Button play = button(getString(R.string.preview), colors.accent, 0, colors.onAccent, 13);
        play.setOnClickListener(view -> showNotificationPreview());
        add(card, play, 15);

        TextView pinTitle = label(getString(R.string.pin_title), 14, colors.text, true);
        pinTitle.setAccessibilityHeading(true);
        add(card, pinTitle, 16);
        add(card, label(getString(R.string.pin_instructions), 13, colors.muted, false), 4);
        return card;
    }

    private LinearLayout buildNotifications() {
        LinearLayout group = card();
        group.addView(sectionTitle(R.string.playback_connections));
        trackSwitch = addSwitch(group, R.string.track_alerts, R.string.track_alerts_detail);
        trackSwitch.setOnCheckedChangeListener((view, enabled) ->
                updateNotificationOption(TRACK_CHANGE_NOTIFICATIONS, enabled));
        divider(group);
        wifiStatus = statusLabel();
        addRow(group, "Wi-Fi Direct", getString(R.string.wifi_direct_detail), wifiStatus, null);
        return group;
    }

    private LinearLayout buildAdvancedSettings() {
        LinearLayout group = card();
        group.setBackground(shape(colors.surface, colors.accent, 17));
        group.addView(sectionTitle(R.string.advanced_settings));
        add(group, buildAdvancedNotifications(), 6);
        add(group, buildPencil(), 10);

        shizukuStatus = statusLabel();
        addRow(group, getString(R.string.shizuku_access), null, shizukuStatus,
                this::requestShizukuPermission);
        divider(group);
        addLink(group, R.string.shizuku_setup, 0, this::showShizukuSetup);
        return group;
    }

    private LinearLayout buildAdvancedNotifications() {
        LinearLayout group = card();
        group.addView(sectionTitle(R.string.notifications));
        appSwitch = addSwitch(group, R.string.app_alerts, R.string.app_alerts_detail);
        appSwitch.setOnCheckedChangeListener((view, enabled) -> {
            if (!updatingControls) changeAppNotifications(enabled);
        });
        return group;
    }

    private void updateNotificationOption(String key, boolean enabled) {
        if (updatingControls) return;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(key, enabled).apply();
        if (enabled && !serviceEnabled(this, "enabled_notification_listeners", NowPlaying.class)) {
            showPermissionBox(R.string.notification_required);
        }
    }

    private LinearLayout buildPencil() {
        LinearLayout group = card();
        if (HuaweiPencilMenu.enabled(this) == null) {
            group.setVisibility(View.GONE);
            return group;
        }
        group.addView(sectionTitle(R.string.pencil_section));

        Button chargingPreview = button(getString(R.string.pencil_preview),
                colors.accentWash, 0, colors.accent, 13);
        chargingPreview.setOnClickListener(view -> showChargingPreview());
        add(group, chargingPreview, 8);

        huaweiSwitch = addSwitch(group, R.string.huawei_popup, R.string.huawei_popup_detail);
        huaweiSwitch.setOnCheckedChangeListener((view, hide) -> {
            if (!updatingControls) setHuaweiPencilMenu(!hide);
        });
        huaweiStatus = label("", 13, colors.muted, false);
        group.addView(huaweiStatus);
        return group;
    }

    private LinearLayout buildPermissions() {
        permissionBox = card();
        permissionBox.addView(sectionTitle(R.string.permissions));
        gesturesStatus = permissionRow(R.string.gestures_access, R.string.gestures_detail,
                () -> openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS, null));
        divider(permissionBox);
        mediaStatus = permissionRow(R.string.notification_access, R.string.notification_access_detail,
                () -> openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, null));
        divider(permissionBox);
        overlayStatus = permissionRow(R.string.overlay_access, R.string.overlay_access_detail,
                () -> openSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
        divider(permissionBox);
        batteryStatus = permissionRow(R.string.battery_access, R.string.battery_access_detail,
                () -> openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, null));
        return permissionBox;
    }

    private TextView permissionRow(int title, int detail, Runnable action) {
        TextView state = statusLabel();
        addRow(permissionBox, getString(title), getString(detail), state, action);
        return state;
    }

    private LinearLayout buildAppearance() {
        LinearLayout group = card();
        group.addView(sectionTitle(R.string.appearance_title));
        String system = getString(R.string.system);
        addChoice(group, R.string.theme, Appearance.THEME, Appearance.LIGHT,
                new String[]{Appearance.SYSTEM, Appearance.LIGHT, Appearance.DARK},
                new String[]{system, getString(R.string.light), getString(R.string.dark)});
        divider(group);
        addChoice(group, R.string.language, Appearance.LANGUAGE, Appearance.SYSTEM,
                new String[]{Appearance.SYSTEM, "th", "en"}, new String[]{system, "ภาษาไทย", "English"});
        return group;
    }

    private void addChoice(LinearLayout group, int title, String key, String fallback,
            String[] values, String[] labels) {
        SharedPreferences preferences = Appearance.preferences(this);
        int selected = java.util.Arrays.asList(values).indexOf(preferences.getString(key, fallback));
        int current = Math.max(0, selected);
        TextView state = statusLabel();
        state.setText(labels[current] + "  ›");
        state.setTextColor(colors.accent);
        addRow(group, getString(title), null, state, () ->
                new AlertDialog.Builder(this).setTitle(title)
                        .setSingleChoiceItems(labels, current, (dialog, which) -> {
                            dialog.dismiss();
                            if (which != current) {
                                preferences.edit().putString(key, values[which]).apply();
                                recreate();
                            }
                        }).setNegativeButton(R.string.close, null).show());
    }

    private LinearLayout buildUpdateCard() {
        LinearLayout group = card();
        group.addView(sectionTitle(R.string.app_name));
        if (installedVersion != null) {
            group.addView(label(getString(R.string.app_version, installedVersion), 14, colors.muted, false));
        }
        updateButton = button(getString(R.string.check_updates), colors.accentWash, 0, colors.accent, 12);
        updateButton.setOnClickListener(view -> checkForUpdates());
        add(group, updateButton, 12);
        updateStatus = label("", 14, colors.muted, false);
        updateStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(group, updateStatus, 8);
        releasesButton = button(getString(R.string.view_releases), colors.surface, colors.border, colors.accent, 12);
        releasesButton.setOnClickListener(view -> openReleases());
        add(group, releasesButton, 8);
        refreshUpdateCard();
        return group;
    }

    private void checkForUpdates() {
        if (checkingUpdates || installedVersion == null) return;
        checkingUpdates = true;
        updateMessage = 0;
        availableUpdate = null;
        refreshUpdateCard();
        updateWorker.execute(() -> {
            try {
                UpdateChecker.Release latest = UpdateChecker.fetchLatest(installedVersion);
                if (latest == null) {
                    runOnUiThread(() -> finishUpdateCheck(R.string.update_release_unavailable, null));
                } else if (UpdateChecker.isNewer(latest.version, installedVersion)) {
                    runOnUiThread(() -> finishUpdateCheck(R.string.update_available_title, latest));
                } else {
                    runOnUiThread(() -> finishUpdateCheck(R.string.update_up_to_date, null));
                }
            } catch (IOException | RuntimeException failure) {
                runOnUiThread(() -> finishUpdateCheck(R.string.update_check_failed, null));
            }
        });
    }

    private void finishUpdateCheck(int message, UpdateChecker.Release release) {
        if (isDestroyed() || isFinishing()) return;
        checkingUpdates = false;
        updateMessage = message;
        availableUpdate = release;
        refreshUpdateCard();
        if (settingsOpen && release != null) showUpdateDetails();
    }

    private void refreshUpdateCard() {
        if (updateButton == null) return;
        updateButton.setText(checkingUpdates ? R.string.checking_updates : R.string.check_updates);
        updateButton.setEnabled(!checkingUpdates && installedVersion != null);
        updateStatus.setVisibility(updateMessage == 0 ? View.GONE : View.VISIBLE);
        if (updateMessage != 0) {
            updateStatus.setText(updateMessage == R.string.update_up_to_date
                    ? getString(updateMessage, installedVersion) : getString(updateMessage));
        }
        releasesButton.setVisibility(updateMessage == 0 || updateMessage == R.string.update_up_to_date
                ? View.GONE : View.VISIBLE);
        releasesButton.setText(availableUpdate == null ? R.string.view_releases : R.string.update_details);
        releasesButton.setOnClickListener(view -> {
            if (availableUpdate != null) showUpdateDetails();
            else openReleases();
        });
    }

    private void showUpdateDetails() {
        UpdateChecker.Release release = availableUpdate;
        String message = getString(R.string.update_available_summary, installedVersion, release.version);
        if (!release.notes.isEmpty()) message += "\n\n" + release.notes;
        new AlertDialog.Builder(this).setTitle(R.string.update_available_title).setMessage(message)
                .setPositiveButton(R.string.view_releases, (dialog, which) -> openReleases())
                .setNegativeButton(R.string.close, null).show();
    }

    private void openReleases() {
        openSettings(Intent.ACTION_VIEW, Uri.parse(UpdateChecker.RELEASES_URL));
    }

    private LinearLayout buildAbout() {
        LinearLayout group = card();
        group.addView(sectionTitle(R.string.about));
        addLink(group, R.string.terms_title, 0, this::showTerms);
        divider(group);
        addLink(group, R.string.diag_title, R.string.diag_detail, this::showDiagnostics);
        divider(group);
        addLink(group, R.string.contact_developer, R.string.contact_detail, this::showContact);
        return group;
    }

    private void addLink(LinearLayout group, int title, int detail, Runnable action) {
        addRow(group, getString(title), detail == 0 ? null : getString(detail),
                label("›", 25, colors.accent, false), action);
    }

    private Switch addSwitch(LinearLayout group, int title, int detail) {
        Switch control = new Switch(this);
        addRow(group, getString(title), getString(detail), control, () -> {
            if (control.isEnabled()) control.toggle();
        });
        return control;
    }

    private void addRow(LinearLayout group, String title, String detail, View trailing, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setMinimumHeight(dp(52));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(8), dp(4), dp(8));
        if (action != null) {
            row.setBackground(ripple(colors.surface, 0, 10));
            row.setOnClickListener(view -> action.run());
        }

        LinearLayout copy = column();
        copy.addView(label(title, 15, colors.text, true));
        if (detail != null) add(copy, label(detail, 13, colors.muted, false), 4);
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));

        LinearLayout.LayoutParams trailingParams = new LinearLayout.LayoutParams(-2, -2);
        trailingParams.setMarginStart(dp(12));
        row.addView(trailing, trailingParams);
        group.addView(row, new LinearLayout.LayoutParams(-1, -2));

        if (trailing instanceof Switch) {
            row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            copy.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            trailing.setContentDescription(title + ". " + detail);
            trailing.setMinimumHeight(dp(48));
        }
    }

    private TextView statusLabel() {
        return label("", 13, colors.muted, true);
    }

    private TextView sectionTitle(int title) {
        TextView view = label(getString(title), 18, colors.text, true);
        view.setAccessibilityHeading(true);
        view.setPadding(0, 0, 0, dp(6));
        return view;
    }

    private void divider(LinearLayout group) {
        View line = new View(this);
        line.setBackgroundColor(colors.border);
        group.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    static boolean trackChangeNotifications(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(TRACK_CHANGE_NOTIFICATIONS, false);
    }

    static boolean appBannersEnabled(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(APP_BANNERS, false)
                && !HuaweiPencilMenu.headsUpEnabled(context);
    }

    static IslandNotification.Style selectedStyle(Context context) {
        boolean notch = context.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(NOTCH_ENABLED, false);
        return notch ? IslandNotification.Style.NOTCH : IslandNotification.Style.ISLAND;
    }

    private void selectStyle(IslandNotification.Style style) {
        if (selectedStyle(this) == style) {
            showNotificationPreview();
            return;
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(NOTCH_ENABLED, style == IslandNotification.Style.NOTCH).apply();
        updateStyleButtons(style);
        DiagLog.record("Dock style changed to " + style);
        StatusBarGestureService.refreshStyle(style);
        animatePreviewStyle(style);
    }

    private void refreshStyle() {
        IslandNotification.Style style = selectedStyle(this);
        updateStyleButtons(style);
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
        screenLayout.topMargin = dp(17);
        previewStage.addView(screen, screenLayout);

        sampleCard = new FrameLayout(this);
        sampleCard.setBackground(shape(0xff05080d, 0, 0));
        sampleCard.setElevation(dp(10));
        LinearLayout sampleContent = new LinearLayout(this);
        sampleContent.setGravity(Gravity.CENTER_VERTICAL);
        sampleContent.setPadding(dp(13), dp(9), dp(13), dp(9));
        ImageView artwork = new ImageView(this);
        artwork.setImageDrawable(previewIcon());
        sampleContent.addView(artwork, new LinearLayout.LayoutParams(dp(34), dp(34)));
        TextView sampleTitle = label(getString(R.string.preview), 14, 0xfff1f4ff, true);
        LinearLayout.LayoutParams sampleTitleLayout = new LinearLayout.LayoutParams(0, -2, 1);
        sampleTitleLayout.setMarginStart(dp(9));
        sampleContent.addView(sampleTitle, sampleTitleLayout);

        sampleCard.addView(sampleContent, new FrameLayout.LayoutParams(dp(205), -2, Gravity.CENTER));
        screen.addView(sampleCard, new FrameLayout.LayoutParams(dp(226), -2,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        setPreviewShape(style == IslandNotification.Style.ISLAND ? 1f : 0f);
        setPreviewWidth(dp(style == IslandNotification.Style.ISLAND ? 205 : 226));
        sampleCard.setTranslationY(dp(style.topOffsetDp()));
    }

    private void updateStyleButtons(IslandNotification.Style style) {
        updateStyleButton(islandStyle, style == IslandNotification.Style.ISLAND);
        updateStyleButton(notchStyle, style == IslandNotification.Style.NOTCH);
    }

    private void setPreviewShape(float amount) {
        previewIslandAmount = amount;
        float pillRadius = dp(36);
        float top = pillRadius * amount;
        float bottom = dp(23) + (pillRadius - dp(23)) * amount;
        ((GradientDrawable) sampleCard.getBackground()).setCornerRadii(
                new float[]{top, top, top, top, bottom, bottom, bottom, bottom});
    }

    private void setPreviewWidth(int width) {
        FrameLayout.LayoutParams size = (FrameLayout.LayoutParams) sampleCard.getLayoutParams();
        if (size.width != width) {
            size.width = width;
            sampleCard.setLayoutParams(size);
        }
    }

    private void animatePreviewStyle(IslandNotification.Style style) {
        if (previewMotion != null) previewMotion.cancel();
        float startShape = previewIslandAmount;
        float endShape = style == IslandNotification.Style.ISLAND ? 1f : 0f;
        int startWidth = sampleCard.getLayoutParams().width;
        int endWidth = dp(style == IslandNotification.Style.ISLAND ? 205 : 226);
        float startY = sampleCard.getTranslationY();
        float endY = dp(style.topOffsetDp());
        float startScale = sampleCard.getScaleX();
        previewMotion = ValueAnimator.ofFloat(0f, 1f);
        previewMotion.setDuration(NotchExpansion.STYLE_TRANSITION_MS);
        previewMotion.setInterpolator(NotchExpansion.STYLE_TRANSITION_EASING);
        previewMotion.addUpdateListener(frame -> {
            float progress = (float) frame.getAnimatedValue();
            float amount = Math.min(1f, progress);
            setPreviewShape(startShape + (endShape - startShape) * amount);
            setPreviewWidth(Math.round(startWidth + (endWidth - startWidth) * amount));
            sampleCard.setTranslationY(startY + (endY - startY) * amount);
            sampleCard.setScaleX(NotchExpansion.styleTransitionScale(startScale, progress));
        });
        previewMotion.start();
    }

    private void updateStyleButton(Button button, boolean selected) {
        button.setSelected(selected);
        button.setTextColor(selected ? colors.onAccent : colors.muted);
        button.setBackground(ripple(selected ? colors.accent : colors.background, 0, 11));
    }

    private void changeAppNotifications(boolean enabled) {
        if (changingHeadsUp || changingHuaweiMenu) {
            refreshStatus();
            return;
        }
        if (enabled && !serviceEnabled(this, "enabled_notification_listeners", NowPlaying.class)) {
            refreshStatus();
            showPermissionBox(R.string.notification_required);
            return;
        }
        if (HuaweiPencilMenu.headsUpEnabled(this) != enabled) {
            updateNotificationOption(APP_BANNERS, enabled);
            return;
        }
        if (!HuaweiPencilMenu.hasPermission()) {
            refreshStatus();
            requestShizukuPermission();
            return;
        }
        changingHeadsUp = true;
        refreshStatus();
        huaweiMenu.setHeadsUpEnabled(!enabled, success -> {
            changingHeadsUp = false;
            if (success) getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(APP_BANNERS, enabled).apply();
            refreshStatus();
            if (!success) Toast.makeText(this, R.string.heads_up_failed, Toast.LENGTH_LONG).show();
        });
    }

    private void setHuaweiPencilMenu(boolean desired) {
        Boolean enabled = HuaweiPencilMenu.enabled(this);
        if (enabled == null || enabled == desired || changingHuaweiMenu || changingHeadsUp) {
            refreshStatus();
            return;
        }
        if (!HuaweiPencilMenu.hasPermission()) {
            refreshStatus();
            Toast.makeText(this, R.string.shizuku_required, Toast.LENGTH_SHORT).show();
            shizukuStatus.requestRectangleOnScreen(new Rect(0, 0, shizukuStatus.getWidth(),
                    shizukuStatus.getHeight()), false);
            return;
        }
        changingHuaweiMenu = true;
        refreshStatus();
        huaweiMenu.setEnabled(desired, success -> {
            changingHuaweiMenu = false;
            PencilWatchService.syncMonitoring(this);
            if (success && desired) StatusBarGestureService.pencilDetached();
            refreshStatus();
            if (!success) Toast.makeText(this, R.string.huawei_failed, Toast.LENGTH_LONG).show();
        });
    }

    private void showShizukuSetup() {
        LinearLayout content = dialogContent();
        LinearLayout methods = column();
        methods.setPadding(dp(10), dp(10), dp(10), dp(10));
        methods.setBackground(shape(colors.accentWash, colors.accent, 12));
        TextView choice = label(getString(R.string.shizuku_choose_method), 14, colors.accent, true);
        choice.setAccessibilityHeading(true);
        choice.setPadding(dp(3), dp(2), dp(3), 0);
        methods.addView(choice, new LinearLayout.LayoutParams(-1, -2));
        add(methods, shizukuMethod(R.string.shizuku_computer, R.string.shizuku_computer_steps,
                "adb shell '" + SHIZUKU_START_COMMAND + "'"), 10);
        TextView alternative = label(getString(R.string.shizuku_or), 13, colors.accent, true);
        alternative.setGravity(Gravity.CENTER);
        add(methods, alternative, 7);
        LinearLayout bugjaeger = shizukuMethod(R.string.shizuku_bugjaeger, R.string.shizuku_bugjaeger_steps,
                SHIZUKU_START_COMMAND);
        addTerm(bugjaeger, R.string.shizuku_port_heading, R.string.shizuku_port_computer);
        add(bugjaeger, shellExample("adb tcpip 5555"), 8);
        add(bugjaeger, label(getString(R.string.shizuku_port_bugjaeger), 14, colors.muted, false), 8);
        add(methods, bugjaeger, 7);
        content.addView(methods);
        add(content, label(getString(R.string.shizuku_setup_finish), 14, colors.muted, false), 12);

        LinearLayout restartNote = column();
        restartNote.setPadding(dp(12), dp(10), dp(12), dp(10));
        restartNote.setBackground(shape(colors.rail, colors.border, 10));
        TextView restartHeading = label(getString(R.string.shizuku_restart_heading), 15, colors.text, true);
        restartHeading.setAccessibilityHeading(true);
        restartNote.addView(restartHeading);
        add(restartNote, label(getString(R.string.shizuku_restart_detail), 14, colors.muted, false), 5);
        add(content, restartNote, 28);
        new AlertDialog.Builder(this).setTitle(R.string.shizuku_setup).setView(dialogScroll(content))
                .setPositiveButton(R.string.close, null).show();
    }

    private LinearLayout shizukuMethod(int title, int details, String command) {
        LinearLayout method = column();
        method.setPadding(dp(10), dp(10), dp(10), dp(10));
        method.setBackground(shape(colors.surface, colors.border, 9));
        TextView heading = label(getString(title), 15, colors.text, true);
        heading.setAccessibilityHeading(true);
        method.addView(heading);
        add(method, label(getString(details), 14, colors.muted, false), 5);
        add(method, shellExample(command), 8);
        return method;
    }

    private TextView shellExample(String command) {
        TextView code = label(command, 13, colors.text, false);
        code.setTypeface(Typeface.MONOSPACE);
        code.setTextIsSelectable(true);
        code.setPadding(dp(10), dp(8), dp(10), dp(8));
        code.setBackground(shape(colors.rail, 0, 8));
        return code;
    }

    private void requestShizukuPermission() {
        if (HuaweiPencilMenu.hasPermission()) return;
        try {
            if (!Shizuku.pingBinder()) {
                Intent launch = getPackageManager().getLaunchIntentForPackage(HuaweiPencilMenu.SHIZUKU_PACKAGE);
                if (launch != null) {
                    startActivity(launch);
                } else {
                    Toast.makeText(this, R.string.shizuku_install, Toast.LENGTH_LONG).show();
                }
            } else if (!Shizuku.isPreV11() && !Shizuku.shouldShowRequestPermissionRationale()) {
                Shizuku.requestPermission(SHIZUKU_PERMISSION);
            } else {
                Toast.makeText(this, R.string.shizuku_authorize,
                        Toast.LENGTH_LONG).show();
            }
        } catch (RuntimeException unavailable) {
            Toast.makeText(this, R.string.shizuku_unavailable, Toast.LENGTH_LONG).show();
        }
    }

    private void showPermissionBox(int message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        permissionBox.requestRectangleOnScreen(new Rect(0, 0, permissionBox.getWidth(),
                permissionBox.getHeight()), false);
    }

    private void openSettings(String action, Uri uri) {
        try {
            startActivity(new Intent(action, uri));
        } catch (ActivityNotFoundException unavailable) {
            Toast.makeText(this, R.string.settings_unavailable, Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onStart() {
        super.onStart();
        WifiDirectStatus.registerChanges(this, wifiChanges, handler);
    }

    @Override protected void onStop() {
        unregisterReceiver(wifiChanges);
        super.onStop();
    }

    @Override protected void onResume() {
        super.onResume();
        PencilWatchService.syncMonitoring(this);
        refreshStatus();
    }

    @Override protected void onDestroy() {
        Shizuku.removeBinderReceivedListener(shizukuConnected);
        Shizuku.removeBinderDeadListener(shizukuDisconnected);
        Shizuku.removeRequestPermissionResultListener(shizukuPermission);
        huaweiMenu.cancel();
        updateWorker.shutdownNow();
        handler.removeCallbacksAndMessages(null);
        if (previewMotion != null) previewMotion.cancel();
        super.onDestroy();
    }

    private void showNotificationPreview() {
        Drawable icon = previewIcon();
        String title = getString(R.string.preview);
        NotchEntry preview = new NotchEntry(NotchEntry.APP_NOTICE + getPackageName(),
                icon, title, null, null);
        if (StatusBarGestureService.showPreview(preview)) return;
        if (!IslandNotification.showOverlay(this, icon, title, null, selectedStyle(this))) {
            showPermissionBox(R.string.overlay_required);
        }
    }

    private Drawable previewIcon() {
        int size = dp(40);
        Bitmap artwork = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Drawable launcher = getDrawable(R.mipmap.ic_launcher);
        launcher.setBounds(0, 0, size, size);
        launcher.draw(new Canvas(artwork));

        Bitmap rounded = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setShader(new BitmapShader(artwork, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        float radius = size * 0.28f;
        new Canvas(rounded).drawRoundRect(0, 0, size, size, radius, radius, paint);
        return new BitmapDrawable(getResources(), rounded);
    }

    private void showChargingPreview() {
        if (StatusBarGestureService.showPreview(new NotchEntry(100))) return;
        if (!IslandNotification.showStatusOverlay(this, getDrawable(R.drawable.pen_widget_tip),
                getString(R.string.pencil_section), getString(R.string.sample_charging),
                getDrawable(R.drawable.ic_pencil_monitor), selectedStyle(this))) {
            showPermissionBox(R.string.overlay_required);
        }
    }

    private void refreshStatus() {
        if (settingsOpen) return;
        setPermissionStatus(gesturesStatus, serviceEnabled(this,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, StatusBarGestureService.class));
        setPermissionStatus(mediaStatus, serviceEnabled(this, "enabled_notification_listeners", NowPlaying.class));
        setPermissionStatus(overlayStatus, Settings.canDrawOverlays(this));
        boolean exempt = batteryUnrestricted(this);
        setStatus(batteryStatus, exempt ? R.string.exempt : R.string.restricted, exempt);
        refreshNotificationControls();
    }

    private void refreshNotificationControls() {
        updatingControls = true;
        if (appSwitch != null) {
            appSwitch.setChecked(appBannersEnabled(this));
            appSwitch.setEnabled(!changingHeadsUp && !changingHuaweiMenu);
        }
        if (trackSwitch != null) trackSwitch.setChecked(trackChangeNotifications(this));
        if (huaweiSwitch != null) {
            Boolean enabled = HuaweiPencilMenu.enabled(this);
            huaweiSwitch.setChecked(Boolean.FALSE.equals(enabled));
            huaweiSwitch.setEnabled(enabled != null && !changingHuaweiMenu && !changingHeadsUp);
            huaweiStatus.setVisibility(changingHuaweiMenu || enabled == null ? View.VISIBLE : View.GONE);
            huaweiStatus.setText(changingHuaweiMenu ? R.string.updating : R.string.unavailable);
        }
        boolean allowed = HuaweiPencilMenu.hasPermission();
        setStatus(shizukuStatus, allowed ? R.string.allowed
                : Shizuku.pingBinder() ? R.string.shizuku_grant : R.string.shizuku_open, allowed);
        updatingControls = false;
        refreshWifiStatus();
    }

    private void refreshWifiStatus() {
        if (wifiStatus == null) return;
        boolean connected = WifiDirectStatus.current(this) != null;
        int state = connected ? R.string.wifi_connected : R.string.wifi_disconnected;
        try {
            getPackageManager().getApplicationInfo(WifiDirectStatus.PACKAGE, 0);
        } catch (PackageManager.NameNotFoundException unavailable) {
            state = R.string.wifi_not_installed;
        }
        setStatus(wifiStatus, state, connected);
    }

    static boolean serviceEnabled(Context context, String setting, Class<?> service) {
        String services = Settings.Secure.getString(context.getContentResolver(), setting);
        if (TextUtils.isEmpty(services)) return false;
        ComponentName expected = new ComponentName(context, service);
        for (String value : services.split(":")) {
            if (expected.equals(ComponentName.unflattenFromString(value))) return true;
        }
        return false;
    }

    static boolean batteryUnrestricted(Context context) {
        PowerManager power = context.getSystemService(PowerManager.class);
        return power != null && power.isIgnoringBatteryOptimizations(context.getPackageName());
    }

    private void setPermissionStatus(TextView view, boolean enabled) {
        setStatus(view, enabled ? R.string.allowed : R.string.needs_access, enabled);
    }

    private void setStatus(TextView view, int text, boolean active) {
        view.setText(text);
        view.setTextColor(active ? colors.success : colors.accent);
        view.setPadding(dp(8), dp(5), dp(8), dp(5));
        view.setBackground(shape(active ? colors.successWash : colors.accentWash, 0, 9));
    }

    private void showTerms() {
        LinearLayout content = dialogContent();
        addTerm(content, R.string.terms_use, R.string.terms_use_detail);
        addTerm(content, R.string.terms_compatibility, R.string.terms_compatibility_detail);
        addTerm(content, R.string.terms_data, R.string.terms_data_detail);
        add(content, label(getString(R.string.terms_contact_detail), 14, colors.muted, false), 12);
        new AlertDialog.Builder(this).setTitle(R.string.terms_title).setView(dialogScroll(content))
                .setPositiveButton(R.string.close, null).show();
    }

    private void addTerm(LinearLayout content, int heading, int detail) {
        add(content, label(getString(heading), 15, colors.text, true), 12);
        add(content, label(getString(detail), 14, colors.muted, false), 5);
    }

    private void showContact() {
        LinearLayout content = dialogContent();
        content.addView(label(getString(R.string.contact_detail), 14, colors.muted, false));
        TextView email = label(SUPPORT_EMAIL, 15, colors.accent, true);
        email.setTextIsSelectable(true);
        add(content, email, 10);
        new AlertDialog.Builder(this).setTitle(R.string.contact_developer).setView(content)
                .setNegativeButton(R.string.close, null)
                .setPositiveButton(R.string.contact_email, (dialog, which) -> composeEmail("NotiDock", ""))
                .show();
    }

    private void showDiagnostics() {
        LinearLayout content = dialogContent();
        TextView report = label(DiagLog.buildReport(this), 12, colors.text, false);
        report.setTypeface(Typeface.MONOSPACE);
        report.setTextIsSelectable(true);
        content.addView(report);
        LinearLayout panel = column();
        ScrollView scroll = dialogScroll(content);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout actions = column();
        actions.setPadding(dp(16), 0, dp(16), 0);
        LinearLayout first = new LinearLayout(this);
        LinearLayout second = new LinearLayout(this);
        actions.addView(first);
        actions.addView(second);
        addDialogAction(first, R.string.diag_refresh, () -> report.setText(DiagLog.buildReport(this)));
        addDialogAction(first, R.string.diag_copy, () -> copyReport(report.getText().toString()));
        addDialogAction(second, R.string.diag_share, () -> shareReport(report.getText().toString()));
        addDialogAction(second, R.string.diag_email, () -> composeEmail(
                "NotiDock Diagnostics", report.getText().toString()));
        panel.addView(actions);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(R.string.diag_title)
                .setView(panel).setPositiveButton(R.string.close, null).show();
        if (dialog.getWindow() != null) {
            int height = getResources().getConfiguration().screenHeightDp;
            dialog.getWindow().setLayout(Math.min(dp(600), getResources().getDisplayMetrics().widthPixels - dp(24)),
                    dp(Math.min(600, height * 9 / 10)));
        }
    }

    private void addDialogAction(LinearLayout row, int title, Runnable action) {
        Button button = button(getString(title), colors.surface, 0, colors.accent, 10);
        button.setOnClickListener(view -> action.run());
        row.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void copyReport(String report) {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("NotiDock Diagnostics", report));
            Toast.makeText(this, R.string.diag_copied, Toast.LENGTH_SHORT).show();
        }
    }

    private void shareReport(String report) {
        Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "NotiDock Diagnostics").putExtra(Intent.EXTRA_TEXT, report);
        startActivity(Intent.createChooser(share, getString(R.string.diag_share)));
    }

    private void composeEmail(String subject, String body) {
        Uri mail = Uri.parse("mailto:" + SUPPORT_EMAIL + "?subject=" + Uri.encode(subject)
                + "&body=" + Uri.encode(body));
        try {
            startActivity(new Intent(Intent.ACTION_SENDTO, mail));
        } catch (ActivityNotFoundException unavailable) {
            Toast.makeText(this, R.string.email_unavailable, Toast.LENGTH_LONG).show();
        }
    }

    private LinearLayout dialogContent() {
        LinearLayout content = column();
        content.setPadding(dp(24), dp(8), dp(24), dp(16));
        return content;
    }

    private ScrollView dialogScroll(View content) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        return scroll;
    }

    private LinearLayout card() {
        LinearLayout view = column();
        view.setBackground(shape(colors.surface, colors.border, 17));
        view.setPadding(dp(17), dp(15), dp(17), dp(12));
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
        return new RippleDrawable(ColorStateList.valueOf((colors.accent & 0x00ffffff) | 0x20000000),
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
