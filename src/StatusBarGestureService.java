package local.droplet.poc;

import android.accessibilityservice.AccessibilityService;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.ActivityOptions;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.media.session.MediaController;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.Toast;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.FrameLayout;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import local.droplet.island.IslandNotification;

public final class StatusBarGestureService extends AccessibilityService {
    private static final int HANDLE_HEIGHT_DP = 28;
    private static final String PIN_FEEDBACK_CARD = "pin-feedback";
    private static final float HANDLE_WIDTH_FRACTION = 0.8f;
    private static final int NOTCH_WIDTH_DP = 255;
    private static final int NOTCH_HEIGHT_DP = 49;
    private static final int NOTCH_CONTROLS_WIDTH_DP = 340;
    private static final long NOTCH_IDLE_MS = 5000L;
    static final long MUSIC_SAMPLE_RETURN_MS = 1000L;
    private static final long HANDOFF_IDLE_MS = 3550L;
    private static final long PINNED_PLAYBACK_CHECK_MS = 2000L;
    private static final long WINDOW_SCAN_DEBOUNCE_MS = 80L;
    private static final String HUAWEI_AUDIO_ACCESSORY = "com.huawei.audioaccessorymanager";
    private static final String HUAWEI_HEADPHONE_POPUP = "com.huawei.audionearby.mvp.view.NearbyActivity";
    private static final long HEADPHONE_POPUP_EXIT_MS = 350L;
    private static final long HEADPHONE_POPUP_FALLBACK_MS = 8000L;
    private static final long TOP_POPUP_EXIT_MS = 450L;
    private static final long POPUP_FADE_MS = 55L;

    private static StatusBarGestureService connected;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable idleDismiss = this::onIdleTimeout;
    private final Runnable transientDismiss = this::expireTransientEntry;
    private final Runnable checkPinnedPlayback = this::checkPinnedPlayback;
    private final Runnable resumeAfterHeadphonePopup = this::resumeAfterHeadphonePopup;
    private final Runnable clearTopSystemPopup = () -> setTopSystemPopup(false);
    private final Runnable scanWindowsTask = this::scanWindowsNow;
    private boolean pendingSystemWindowScan;
    private boolean pendingForegroundScan;
    private boolean screenInteractive = true;
    private boolean ready;
    private WindowManager windows;
    private FrameLayout surface;
    private ObjectAnimator popupMotion;
    private ValueAnimator styleMotion;
    private NotchExpansion mediaNotch;
    private NotchEntry primaryEntry;
    private NotchEntry secondaryEntry;
    private boolean secondaryOnLeft;
    private NotchEntry pendingPencil;
    private NotchEntry pendingAppNotice;
    private NotchEntry transientEntry;
    private boolean prioritizedNotice;
    private MusicAppTransition musicTransition;
    private boolean open;
    private boolean expanded;
    private boolean handoff;
    private boolean canExpand;
    private String foregroundApp;
    private final Map<String, Long> lastOpened = new HashMap<>();
    private boolean headphonePopup;
    private boolean topSystemPopup;
    private boolean topPopupPresent;
    private boolean pencilPopup;
    private boolean notificationShade;
    private boolean notchLocked;
    private boolean wasPlayingLocked;
    private boolean closing;
    private boolean listeningForScreen;
    private boolean wifiDirectShown;
    private float downX;
    private float downY;
    private boolean singlePointer;

    static boolean offer(NotchEntry entry) {
        return connected != null && connected.offerEntry(entry);
    }

    static void refreshStyle(IslandNotification.Style style) {
        if (connected != null) {
            connected.animateStyle(style);
        }
    }

    static void refreshDockSize() {
        StatusBarGestureService service = connected;
        if (service == null || !service.ready) return;
        if (service.open) {
            service.closePanel("Dock size changed");
        } else {
            service.showHandle();
        }
    }

    static void refreshHandle() {
        StatusBarGestureService service = connected;
        if (service != null) {
            service.main.post(service::syncHandle);
        }
    }

    static void refreshIslandGap() {
        StatusBarGestureService service = connected;
        if (service == null || service.mediaNotch == null || service.closing
                || (service.styleMotion != null && service.styleMotion.isRunning())) {
            return;
        }
        int offset = service.dockTopOffset(MainActivity.selectedStyle(service));
        service.surface.setPadding(0, offset, 0, 0);
    }

    private void animateStyle(IslandNotification.Style style) {
        if (surface == null || mediaNotch == null || closing) {
            return;
        }
        if (styleMotion != null) {
            styleMotion.cancel();
        }
        FrameLayout panel = surface;
        NotchExpansion card = mediaNotch;
        float target = style == IslandNotification.Style.ISLAND ? 1f : 0f;
        float startShape = card.islandAmount();
        float startScale = panel.getScaleX();
        int startOffset = panel.getPaddingTop();
        styleMotion = ValueAnimator.ofFloat(0f, 1f);
        styleMotion.setDuration(NotchExpansion.STYLE_TRANSITION_MS);
        styleMotion.setInterpolator(NotchExpansion.STYLE_TRANSITION_EASING);
        styleMotion.addUpdateListener(frame -> {
            float progress = (float) frame.getAnimatedValue();
            float fraction = Math.min(1f, progress);
            float amount = startShape + (target - startShape) * fraction;
            panel.setScaleX(NotchExpansion.styleTransitionScale(startScale, progress));
            card.setIslandAmount(amount);
            int offset = Math.round(startOffset + (dockTopOffset(style) - startOffset) * fraction);
            if (panel.getPaddingTop() != offset) {
                panel.setPadding(0, offset, 0, 0);
            }
        });
        styleMotion.start();
    }

    static boolean showPreview(NotchEntry entry) {
        StatusBarGestureService service = connected;
        return service != null && service.ready
                && (service.showingSystemPopup() || service.offerEntry(entry) || service.showPanel(null, entry));
    }

    static boolean showMusicSample(NotchEntry entry) {
        StatusBarGestureService service = connected;
        if (service == null || !service.ready || service.showingSystemPopup()) return false;
        if (service.open && !service.closing && entry.key.equals(service.primaryEntry.key)) return true;
        return service.showPanel(null, entry);
    }

    static boolean popupBlocksMusicSample() {
        return connected != null && connected.showingSystemPopup();
    }

    static boolean systemBannerVisible() {
        return connected != null && connected.topSystemPopup;
    }

    static boolean returnMusicSample(NotchEntry entry) {
        if (!showMusicSample(entry)) return false;
        connected.scheduleMusicSampleDismissal();
        return true;
    }

    private void scheduleMusicSampleDismissal() {
        main.removeCallbacks(idleDismiss);
        main.postDelayed(idleDismiss, MUSIC_SAMPLE_RETURN_MS);
    }

    static boolean showPencil(int batteryLevel) {
        return connected != null && connected.showPencilEntry(new NotchEntry(batteryLevel));
    }

    static void showAppNotice(NotchEntry entry) {
        if (connected != null) {
            connected.displayAppNotice(entry);
        }
    }

    private void displayAppNotice(NotchEntry entry) {
        if (notificationShade || !MainActivity.appBannersEnabled(this)
                || !ready || getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            return;
        }
        if (closing || showingSystemPopup()) {
            pendingAppNotice = entry;
        } else if (open) {
            offerEntry(entry);
        } else {
            showPanel(null, entry);
        }
    }

    private void showPendingAppNotice() {
        if (pendingAppNotice != null && !closing && !showingSystemPopup()) {
            NotchEntry entry = pendingAppNotice;
            pendingAppNotice = null;
            displayAppNotice(entry);
        }
    }

    static void trackChanged(NowPlaying.Track track) {
        if (connected != null) {
            connected.showTrackChange(track);
        }
    }

    private void showTrackChange(NowPlaying.Track track) {
        if (notchLocked || showingSystemPopup() || !ready || closing || isForegroundTrack(track)
                || getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            return;
        }
        if (!open) {
            showPanel(track);
            log("Track change shown");
        } else if (mediaNotch != null) {
            NotchEntry entry = new NotchEntry(new NowPlaying.Snapshot(track, true, null));
            if (entry.key.equals(primaryEntry.key) || (secondaryEntry != null && entry.key.equals(secondaryEntry.key))) {
                if (!expanded) {
                    restartIdleTimeout();
                }
            } else {
                offerEntry(entry);
            }
        }
    }

    static void yieldToPencilPopup(boolean visible) {
        if (connected != null && connected.pencilPopup != visible) {
            connected.pencilPopup = visible;
            connected.updateSystemPopupVisibility(true);
            connected.log(visible ? "NotiDock yielding to Huawei pencil popup"
                    : "Huawei pencil popup display period ended");
        }
    }

    private boolean showingSystemPopup() {
        return headphonePopup || topSystemPopup || pencilPopup || notificationShade;
    }

    private void updateSystemPopupVisibility(boolean animate) {
        boolean hide = showingSystemPopup();
        if (musicTransition != null) {
            musicTransition.setVisibility(hide ? View.INVISIBLE : View.VISIBLE);
        }
        FrameLayout panel = surface;
        if (panel != null) {
            boolean canAnimate = !closing && !notificationShade && mediaNotch != null
                    && (hide ? panel.getVisibility() == View.VISIBLE
                            : panel.getVisibility() != View.VISIBLE || popupMotion != null);
            if (animate && canAnimate) {
                animateForSystemPopup(panel, hide);
            } else {
                if (popupMotion != null) {
                    cancelPopupMotion();
                    panel.setTranslationY(0f);
                    panel.setAlpha(1f);
                }
                panel.setVisibility(hide ? View.INVISIBLE : View.VISIBLE);
            }
        }
        schedulePinnedPlaybackCheck();
        if (!hide) {
            showPendingAppNotice();
        }
    }

    private void animateForSystemPopup(FrameLayout panel, boolean hide) {
        cancelPopupMotion();
        if (hide) {
            popupMotion = ObjectAnimator.ofFloat(panel, View.ALPHA, 0f);
            popupMotion.setDuration(POPUP_FADE_MS);
            popupMotion.setInterpolator(new DecelerateInterpolator(2.4f));
        } else {
            panel.setTranslationY(-Math.max(mediaNotch.compactHeight(), panel.getHeight()));
            panel.setAlpha(1f);
            panel.setVisibility(View.VISIBLE);
            popupMotion = ObjectAnimator.ofFloat(panel, View.TRANSLATION_Y, 0f);
            popupMotion.setDuration(210L);
            popupMotion.setInterpolator(new AccelerateDecelerateInterpolator());
        }
        popupMotion.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                popupMotion = null;
                if (hide) {
                    panel.setVisibility(View.INVISIBLE);
                    panel.setAlpha(1f);
                    panel.setTranslationY(0f);
                    log("NotiDock faded out for system popup");
                } else {
                    log("NotiDock slid back after system popup");
                }
            }
        });
        popupMotion.start();
    }

    private void cancelPopupMotion() {
        if (popupMotion != null) {
            popupMotion.removeAllListeners();
            popupMotion.cancel();
            popupMotion = null;
        }
    }

    private void refreshWifiDirect() {
        NotchEntry entry = WifiDirectStatus.current(this);
        if (entry == null) {
            wifiDirectShown = false;
            removeStatusEntry(WifiDirectStatus.PACKAGE, "Wi-Fi Direct disconnected");
        } else if (!wifiDirectShown && ready
                && !getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            wifiDirectShown = offerEntry(entry) || showPanel(null, entry);
        }
        syncHandle();
    }

    private final BroadcastReceiver wifiDirectChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            refreshWifiDirect();
        }
    };

    static void pencilDetached() {
        if (connected != null) {
            connected.removePencilEntry();
        }
    }

    private boolean showPencilEntry(NotchEntry entry) {
        if (notificationShade) {
            return true;
        }
        if (!ready || getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            return false;
        }
        if (closing) {
            pendingPencil = entry;
            return true;
        }
        if (open) {
            return offerEntry(entry);
        }
        return showPanel(null, entry);
    }

    private void removePencilEntry() {
        pendingPencil = null;
        removeStatusEntry(NotchEntry.PENCIL, "Pencil detached");
    }

    private void removeStatusEntry(String key, String reason) {
        if (closing || primaryEntry == null) {
            return;
        }
        if (secondaryEntry != null && key.equals(secondaryEntry.key)) {
            if (transientEntry == secondaryEntry) {
                clearTransientTimeout();
            }
            secondaryEntry = null;
            mediaNotch.clearChip();
        }
        if (key.equals(primaryEntry.key)) {
            if (prioritizedNotice && transientEntry == primaryEntry) {
                expireTransientEntry();
                return;
            }
            if (transientEntry == primaryEntry) {
                clearTransientTimeout();
            }
            if (secondaryEntry == null) {
                closePanel(reason);
            } else {
                primaryEntry = secondaryEntry;
                secondaryEntry = null;
                displayPrimary();
                mediaNotch.clearChip();
                restartIdleTimeout();
            }
        }
    }

    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                screenInteractive = false;
                main.removeCallbacks(scanWindowsTask);
                pendingSystemWindowScan = false;
                pendingForegroundScan = false;
                main.removeCallbacks(resumeAfterHeadphonePopup);
                headphonePopup = false;
                main.removeCallbacks(clearTopSystemPopup);
                topSystemPopup = false;
                topPopupPresent = false;
                notificationShade = false;
                pendingAppNotice = null;
                ready = false;
                removeSurface();
            } else {
                screenInteractive = true;
                updateSystemWindows();
                showHandleWhenUnlocked();
                refreshWifiDirect();
            }
        }
    };

    @Override
    protected void onServiceConnected() {
        windows = getSystemService(WindowManager.class);
        notchLocked = MainActivity.playbackPinned(this);
        connected = this;
        IslandNotification.setNotchReceiver((context, icon, title, message, statusIcon) ->
                offerEntry(new NotchEntry(context.getPackageName(), icon, title, message, statusIcon)));
        if (!listeningForScreen) {
            IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screen, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(screen, filter);
            }
            WifiDirectStatus.registerChanges(this, wifiDirectChanges, main);
            listeningForScreen = true;
        }
        PowerManager pm = getSystemService(PowerManager.class);
        screenInteractive = pm == null || pm.isInteractive();
        updateSystemWindows();
        updateForegroundApp();
        log("Accessibility service connected");
        showHandleWhenUnlocked();
        refreshWifiDirect();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!screenInteractive) {
            return;
        }
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            int changes = AccessibilityEvent.WINDOWS_CHANGE_ADDED | AccessibilityEvent.WINDOWS_CHANGE_REMOVED
                    | AccessibilityEvent.WINDOWS_CHANGE_FOCUSED | AccessibilityEvent.WINDOWS_CHANGE_BOUNDS
                    | AccessibilityEvent.WINDOWS_CHANGE_TITLE;
            if (Build.VERSION.SDK_INT < 28 || (event.getWindowChanges() & changes) != 0) {
                scheduleWindowScan(true, true);
            }
            return;
        }
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || event.getPackageName() == null || event.getClassName() == null) {
            return;
        }
        String pkg = event.getPackageName().toString();
        String windowClass = event.getClassName().toString();
        if (HUAWEI_AUDIO_ACCESSORY.equals(pkg)) {
            if (HUAWEI_HEADPHONE_POPUP.equals(windowClass)) {
                hideForHeadphonePopup();
                return;
            }
            if (headphonePopup) {
                return;
            }
        }
        // UI views can emit window-state events while their activity is already in PiP.
        if ((getPackageName().equals(pkg) && !MainActivity.class.getName().equals(windowClass))
                || "com.android.systemui".equals(pkg)
                || windowClass.startsWith("android.") || windowClass.startsWith("androidx.")) {
            return;
        }
        if (headphonePopup) {
            main.removeCallbacks(resumeAfterHeadphonePopup);
            main.postDelayed(resumeAfterHeadphonePopup, HEADPHONE_POPUP_EXIT_MS);
        }
        scheduleWindowScan(false, true);
    }

    private void scheduleWindowScan(boolean checkSystem, boolean checkForeground) {
        pendingSystemWindowScan |= checkSystem;
        pendingForegroundScan |= checkForeground;
        main.removeCallbacks(scanWindowsTask);
        main.postDelayed(scanWindowsTask, WINDOW_SCAN_DEBOUNCE_MS);
    }

    private void scanWindowsNow() {
        boolean checkSystem = pendingSystemWindowScan;
        boolean checkForeground = pendingForegroundScan;
        pendingSystemWindowScan = false;
        pendingForegroundScan = false;
        if (!screenInteractive || (!checkSystem && !checkForeground)) {
            return;
        }
        List<AccessibilityWindowInfo> windowList = getWindows();
        try {
            if (checkSystem) {
                updateSystemWindowsFromList(windowList);
            }
            if (checkForeground) {
                updateForegroundApp(focusedAppPackageFromList(windowList));
            }
        } finally {
            for (AccessibilityWindowInfo window : windowList) {
                window.recycle();
            }
        }
    }

    private String focusedAppPackage() {
        List<AccessibilityWindowInfo> windowList = getWindows();
        try {
            return focusedAppPackageFromList(windowList);
        } finally {
            for (AccessibilityWindowInfo window : windowList) {
                window.recycle();
            }
        }
    }

    private String focusedAppPackageFromList(List<AccessibilityWindowInfo> windowList) {
        String pkg = null;
        for (AccessibilityWindowInfo window : windowList) {
            if (window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION
                    && window.isFocused() && !window.isInPictureInPictureMode()) {
                AccessibilityNodeInfo root = window.getRoot();
                if (root != null) {
                    CharSequence name = root.getPackageName();
                    if (name != null) {
                        pkg = name.toString();
                    }
                    root.recycle();
                }
            }
        }
        return pkg;
    }

    private void updateForegroundApp() {
        updateForegroundApp(focusedAppPackage());
    }

    private void updateForegroundApp(String pkg) {
        // The recents gesture can emit window-state events while no app window has focus.
        String previous = foregroundApp;
        if (pkg == null || pkg.equals(previous)) {
            return;
        }
        foregroundApp = pkg;
        lastOpened.put(pkg, SystemClock.elapsedRealtime());
        if (mediaNotch != null && musicTransition == null
                && (isForegroundTrack(primaryEntry) || isForegroundTrack(secondaryEntry)
                        || NowPlaying.isPlayingFrom(this, pkg))) {
            closePanel("Media app opened: " + pkg, true);
            return;
        }
        schedulePinnedPlaybackCheck();
        syncHandle();
        if (notificationShade || previous == null || !ready) {
            return;
        }
        main.postDelayed(() -> {
            if (showingSystemPopup() || !pkg.equals(foregroundApp) || !ready
                    || !pkg.equals(focusedAppPackage())) {
                return;
            }
            NowPlaying.Track track = NowPlaying.playingFrom(this, previous);
            if (track != null) {
                if (!open || closing) {
                    showPanel(track);
                    log("Media handoff");
                } else {
                    offerEntry(new NotchEntry(new NowPlaying.Snapshot(track, true, null)));
                }
            }
        }, 120);
    }

    private void updateSystemWindows() {
        if (windows == null) return;
        List<AccessibilityWindowInfo> windowList = getWindows();
        try {
            updateSystemWindowsFromList(windowList);
        } finally {
            for (AccessibilityWindowInfo window : windowList) {
                window.recycle();
            }
        }
    }

    private void updateSystemWindowsFromList(List<AccessibilityWindowInfo> windowList) {
        if (windows == null) return;
        Rect display;
        int statusBarHeight;
        if (Build.VERSION.SDK_INT >= 30) {
            WindowMetrics metrics = windows.getMaximumWindowMetrics();
            display = metrics.getBounds();
            statusBarHeight = metrics.getWindowInsets()
                    .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top;
        } else {
            Point size = new Point();
            windows.getDefaultDisplay().getRealSize(size);
            display = new Rect(0, 0, size.x, size.y);
            statusBarHeight = dp(40);
        }
        int dockWidth = dockDp(expanded || secondaryEntry != null ? NOTCH_CONTROLS_WIDTH_DP : NOTCH_WIDTH_DP);
        int dockBottom = display.top + dockDp(NOTCH_HEIGHT_DP)
                + dockTopOffset(MainActivity.selectedStyle(this));
        if (expanded && surface != null) dockBottom = display.top + surface.getHeight();
        Rect dock = new Rect(display.centerX() - dockWidth / 2, display.top,
                display.centerX() + dockWidth / 2, dockBottom);

        boolean shadeVisible = false;
        boolean popupVisible = false;
        Rect bounds = new Rect();
        for (AccessibilityWindowInfo window : windowList) {
            if (window.getType() == AccessibilityWindowInfo.TYPE_SYSTEM) {
                window.getBoundsInScreen(bounds);
                if (window.isFocused() && isNotificationShadeWindow(window, bounds, display)) {
                    shadeVisible = true;
                } else if (bounds.height() < display.height() / 2
                        && bounds.bottom > display.top + statusBarHeight
                        && Rect.intersects(dock, bounds)) {
                    // Huawei exposes its headphone banner as an untitled, unfocused system window.
                    popupVisible = true;
                }
            }
        }
        if (popupVisible) {
            main.removeCallbacks(clearTopSystemPopup);
            setTopSystemPopup(true);
        } else if (topPopupPresent) {
            main.postDelayed(clearTopSystemPopup, TOP_POPUP_EXIT_MS);
        }
        topPopupPresent = popupVisible;
        updateNotificationShade(shadeVisible);
    }

    private void setTopSystemPopup(boolean visible) {
        if (topSystemPopup == visible) return;
        topSystemPopup = visible;
        updateSystemPopupVisibility(true);
        log(visible ? "Top system popup detected" : "Top system popup cleared");
    }

    private void updateNotificationShade(boolean visible) {
        if (notificationShade == visible) {
            return;
        }

        notificationShade = visible;
        if (visible) {
            pendingAppNotice = null;
            if (open || surface != null) {
                showHandle();
            }
        } else {
            updateSystemPopupVisibility(false);
            syncHandle();
        }
        log(visible ? "Notification shade opened" : "Notification shade closed");
    }

    private boolean isNotificationShadeWindow(AccessibilityWindowInfo window, Rect bounds, Rect display) {
        CharSequence title = window.getTitle();
        if ("NotificationShade".contentEquals(title == null ? "" : title)) {
            return true;
        }
        // MatePad exposes its shade as an untitled, full-display system window.
        return title == null && "HUAWEI".equalsIgnoreCase(Build.MANUFACTURER)
                && Build.VERSION.SDK_INT >= 30 && bounds.equals(display);
    }

    private void hideForHeadphonePopup() {
        if (!headphonePopup) {
            headphonePopup = true;
            updateSystemPopupVisibility(true);
            log("Droplet hidden for Huawei headphone popup");
        }
        main.removeCallbacks(resumeAfterHeadphonePopup);
        main.postDelayed(resumeAfterHeadphonePopup, HEADPHONE_POPUP_FALLBACK_MS);
    }

    private void resumeAfterHeadphonePopup() {
        headphonePopup = false;
        updateSystemPopupVisibility(true);
        log("Droplet resumed after Huawei headphone popup");
    }

    @Override
    public void onInterrupt() {}

    @Override
    public void onDestroy() {
        if (connected == this) {
            connected = null;
            IslandNotification.setNotchReceiver(null);
        }
        main.removeCallbacksAndMessages(null);
        ready = false;
        removeSurface();
        if (listeningForScreen) {
            unregisterReceiver(screen);
            unregisterReceiver(wifiDirectChanges);
            listeningForScreen = false;
        }
        super.onDestroy();
    }

    private void showHandleWhenUnlocked() {
        if (!ready && getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            ready = true;
            showHandle();
        }
    }

    private void showHandle() {
        removeSurface();
        syncHandle();
        schedulePinnedPlaybackCheck();
    }

    private boolean shouldShowHandle() {
        if (!ready || open || notificationShade) {
            return false;
        }
        NowPlaying.Snapshot snapshot = NowPlaying.current(this, lastOpened);
        if (!snapshot.hasAccess) {
            return false;
        }
        if (snapshot.track != null && snapshot.track.playing) {
            return !isForegroundTrack(snapshot.track);
        }
        if (snapshot.recording != null) {
            return true;
        }
        return WifiDirectStatus.current(this) != null;
    }

    private void syncHandle() {
        if (open) {
            return;
        }
        boolean needed = shouldShowHandle();
        if (needed && surface == null) {
            FrameLayout handle = newSurface("Open NotiDock");
            handle.setBackgroundColor(Color.TRANSPARENT);
            addSurface(handle, Math.round(dockDp(NOTCH_WIDTH_DP) * HANDLE_WIDTH_FRACTION), dp(HANDLE_HEIGHT_DP));
        } else if (!needed && surface != null) {
            removeSurface();
        }
    }

    private void showPanel(NowPlaying.Track departingTrack) {
        showPanel(departingTrack, null, false);
    }

    private boolean showPanel(NowPlaying.Track departingTrack, NotchEntry statusEntry) {
        return showPanel(departingTrack, statusEntry, false);
    }

    private boolean showPanel(NowPlaying.Track departingTrack, NotchEntry statusEntry, boolean allowNotifications) {
        if (notificationShade) {
            return false;
        }
        IslandNotification.Style style = MainActivity.selectedStyle(this);
        NowPlaying.Snapshot snapshot = statusEntry != null ? null : departingTrack == null
                ? NowPlaying.current(this, lastOpened)
                : new NowPlaying.Snapshot(departingTrack, true, null);
        if (snapshot != null && snapshot.track == null && snapshot.recording == null) {
            statusEntry = WifiDirectStatus.current(this);
        }
        if (snapshot != null && isForegroundTrack(snapshot.track)) {
            if (!open && allowNotifications) {
                openNotifications();
            }
            return true;
        }
        if (!open && ready
                && statusEntry == null && snapshot != null && snapshot.hasAccess && MediaPanel.height(snapshot) == 0) {
            syncHandle();
            if (allowNotifications) {
                openNotifications();
                return true;
            }
            return false;
        }
        removeSurface();
        FrameLayout panel = newSurface("NotiDock. Tap for controls or swipe down for system notifications.");
        primaryEntry = statusEntry == null ? new NotchEntry(snapshot) : statusEntry;
        canExpand = primaryEntry.canExpand();
        int displayWidth = getResources().getDisplayMetrics().widthPixels;
        int lane = Math.min(dp(64), displayWidth / 7);
        int expandedWidth = Math.min(dockDp(NOTCH_CONTROLS_WIDTH_DP), displayWidth - 2 * lane);
        int compactHeight = dockDp(NOTCH_HEIGHT_DP);
        Context dockContext = this;
        int densityDpi = dockDensityDpi();
        if (densityDpi != getResources().getConfiguration().densityDpi) {
            Configuration configuration = new Configuration();
            configuration.densityDpi = densityDpi;
            dockContext = createConfigurationContext(configuration);
        }
        mediaNotch = new NotchExpansion(dockContext, primaryEntry, Math.min(dockDp(NOTCH_WIDTH_DP), expandedWidth),
                compactHeight, expandedWidth, maximumPanelHeight(), lane);
        mediaNotch.setIslandAmount(style == IslandNotification.Style.ISLAND ? 1f : 0f);
        panel.setPadding(0, dockTopOffset(style), 0, 0);
        panel.addView(mediaNotch, new FrameLayout.LayoutParams(-1, -1));
        panel.setHapticFeedbackEnabled(false);
        panel.setOnLongClickListener(this::toggleNotchLock);
        // Reserve both sides up front to keep the primary card centered during a swap.
        if (!addSurface(panel, mediaNotch.windowWidth(), dockWindowHeight(compactHeight))) {
            showHandle();
            return false;
        }
        open = true;
        handoff = departingTrack != null || statusEntry != null;
        log(statusEntry == null ? "Panel opened" : "Status panel opened: " + statusEntry.key);
        mediaNotch.reveal(handoff);
        restartIdleTimeout();
        wasPlayingLocked = isPlayingLocked();
        updateLockedDescription();
        schedulePinnedPlaybackCheck();
        return true;
    }

    private boolean offerEntry(NotchEntry entry) {
        if (!open || closing || mediaNotch == null) {
            return false;
        }
        if (isForegroundTrack(entry)) {
            return true;
        }
        if (!expanded && !entry.isMusicCard()
                && (primaryEntry.isMusicCard() || (secondaryEntry != null && secondaryEntry.isMusicCard()))) {
            prioritizeNotice(entry);
            return true;
        }
        if (prioritizedNotice && primaryEntry == transientEntry && entry.isPlaying()) {
            updatePriorityMusicChip(entry);
            return true;
        }
        if (notchLocked && entry.isPlaying()) {
            showPinnedTrack(entry);
            return true;
        }
        if (primaryEntry.key.equals(entry.key)) {
            if (NotchEntry.PENCIL.equals(entry.key) || entry.isAppNotice()) {
                primaryEntry = entry;
                displayPrimary();
                if (isPlayingLocked()) {
                    scheduleTransientTimeout(entry);
                }
                restartIdleTimeout();
            }
            return true;
        }
        if (isPlayingLocked() && !primaryEntry.isPlaying()) {
            // Keep the pinned player when replacing the temporary card that was selected.
            primaryEntry = secondaryEntry;
            displayPrimary();
        }
        secondaryEntry = entry;
        secondaryOnLeft = false;
        mediaNotch.setChip(entry, secondaryOnLeft, this::swapEntries);
        handoff = false;
        if (isPlayingLocked()) {
            scheduleTransientTimeout(entry);
        }
        restartIdleTimeout();
        log("Secondary card: " + entry.key);
        return true;
    }

    private void swapEntries() {
        boolean returningToMusic = primaryEntry != null && !primaryEntry.isMusicCard()
                && secondaryEntry != null && secondaryEntry.isMusicCard();
        swapEntries(returningToMusic);
    }

    private void swapEntries(boolean removeOutgoing) {
        swapEntries(removeOutgoing, !secondaryOnLeft, false);
    }

    private void swapEntries(boolean removeOutgoing, boolean outgoingOnLeft, boolean detachMusic) {
        if (closing || mediaNotch == null || mediaNotch.isSwapping() || secondaryEntry == null) {
            return;
        }
        NotchEntry outgoing = primaryEntry;
        if (removeOutgoing && outgoing == transientEntry) {
            clearTransientTimeout();
        }
        outgoing.expanded = false;
        primaryEntry = secondaryEntry;
        primaryEntry.expanded = false;
        secondaryEntry = outgoing;
        secondaryOnLeft = outgoingOnLeft;
        expanded = false;
        canExpand = primaryEntry.canExpand();
        mediaNotch.swap(primaryEntry, outgoing, secondaryOnLeft, detachMusic, removeOutgoing, this::swapEntries, () -> {
            resizeNotch(mediaNotch.compactHeight());
            if (removeOutgoing && secondaryEntry == outgoing) {
                secondaryEntry = null;
                mediaNotch.clearChip();
                if (NotchEntry.SAMPLE_MUSIC.equals(primaryEntry.key)) {
                    scheduleMusicSampleDismissal();
                }
            }
        });
        surface.setContentDescription(primaryEntry.label());
        restartIdleTimeout();
        log("Primary card: " + primaryEntry.key + (removeOutgoing ? ", secondary dismissed"
                : ", secondary side=" + (secondaryOnLeft ? "left" : "right")));
    }

    private void prioritizeNotice(NotchEntry entry) {
        if (primaryEntry.isMusicCard()) {
            mediaNotch.prepareIncomingChip(entry, false, this::swapEntries);
            secondaryEntry = entry;
            swapEntries(false, false, true);
        } else {
            primaryEntry = entry;
            displayPrimary();
            if (!mediaNotch.isMusicDetached()) {
                updatePriorityMusicChip(secondaryEntry);
            }
        }
        handoff = false;
        scheduleTransientTimeout(entry, true);
        restartIdleTimeout();
        log("Priority card: " + entry.key + ", music on right");
    }

    private void updatePriorityMusicChip(NotchEntry entry) {
        secondaryEntry = entry;
        secondaryOnLeft = false;
        mediaNotch.setDetachedMusic(entry, this::swapEntries);
    }

    private void displayPrimary() {
        expanded = primaryEntry.expanded;
        canExpand = primaryEntry.canExpand();
        mediaNotch.setEntry(primaryEntry);
        resizeNotch(expanded ? mediaNotch.expandedHeight() : mediaNotch.compactHeight());
        surface.setContentDescription(primaryEntry.label());
    }

    private int dockWindowHeight(int contentHeight) {
        return contentHeight + dp(MainActivity.MAX_ISLAND_GAP);
    }

    private void resizeNotch(int height) {
        height = dockWindowHeight(height);
        WindowManager.LayoutParams layout = (WindowManager.LayoutParams) surface.getLayoutParams();
        int outsideTouch = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        int flags = expanded ? layout.flags | outsideTouch : layout.flags & ~outsideTouch;
        if (layout.height != height || layout.flags != flags) {
            layout.height = height;
            layout.flags = flags;
            windows.updateViewLayout(surface, layout);
        }
    }

    private int maximumPanelHeight() {
        return Math.max(dp(MediaPanel.RECORDING_HEIGHT),
                getResources().getDisplayMetrics().heightPixels - dp(24));
    }

    private void showControls() {
        expanded = true;
        expandNotch();
        handoff = false;
        log("Controls opened");
        restartIdleTimeout();
    }

    private void expandNotch() {
        FrameLayout panel = surface;
        NotchExpansion expansion = mediaNotch;
        primaryEntry.expanded = true;
        resizeNotch(expansion.expandedHeight());
        panel.setContentDescription("NotiDock controls");
        panel.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                panel.getViewTreeObserver().removeOnPreDrawListener(this);
                if (surface == panel && !closing && expanded) {
                    expansion.expand();
                }
                return true;
            }
        });
    }

    private void collapseNotchControls() {
        if (!expanded || mediaNotch == null) {
            return;
        }
        expanded = false;
        primaryEntry.expanded = false;
        surface.setContentDescription(primaryEntry.label());
        mediaNotch.collapse(() -> resizeNotch(mediaNotch.compactHeight()));
        log("Controls collapsed");
    }

    private void collapseControlsFromOutside(View source) {
        if (surface != source || !expanded || closing) {
            return;
        }
        collapseNotchControls();
        restartIdleTimeout();
    }

    private boolean toggleNotchLock(View panel) {
        if (surface != panel || !open || closing || mediaNotch == null || mediaNotch.isSwapping()
                || !primaryEntry.isPlaying()) {
            return false;
        }
        MainActivity.setPlaybackPinned(this, !notchLocked);
        mediaNotch.animatePress();
        return true;
    }

    static void refreshPlaybackPin(boolean pinned) {
        if (connected != null) connected.applyPlaybackPin(pinned);
    }

    private void applyPlaybackPin(boolean pinned) {
        if (notchLocked == pinned) return;
        notchLocked = pinned;
        wasPlayingLocked = isPlayingLocked();
        updateLockedDescription();
        if (!prioritizedNotice) {
            if (wasPlayingLocked) {
                NotchEntry temporary = primaryEntry.isPlaying() ? secondaryEntry : primaryEntry;
                if (temporary != null) scheduleTransientTimeout(temporary);
            } else if (!pinned) {
                clearTransientTimeout();
            }
        }
        restartIdleTimeout();
        schedulePinnedPlaybackCheck();
        showPlaybackPinFeedback(pinned);
        log(notchLocked ? "Notch locked" : "Notch unlocked");
    }

    private void showPlaybackPinFeedback(boolean pinned) {
        if (!ready || showingSystemPopup()) return;
        boolean openedForFeedback = !open || closing;
        if (openedForFeedback) {
            NowPlaying.Track track = NowPlaying.playingTrackOutside(this, foregroundApp);
            if (track != null) {
                showPanel(track);
            } else {
                showPanel(null, pinFeedbackCard(pinned));
            }
        } else if (PIN_FEEDBACK_CARD.equals(primaryEntry.key)) {
            primaryEntry = pinFeedbackCard(pinned);
            displayPrimary();
        }
        if (mediaNotch == null) return;
        mediaNotch.showPinFeedback(pinned);
        if ((openedForFeedback || PIN_FEEDBACK_CARD.equals(primaryEntry.key)) && !isPlayingLocked()) {
            main.removeCallbacks(idleDismiss);
            main.postDelayed(idleDismiss, NotchExpansion.PIN_FEEDBACK_MS);
        }
    }

    private NotchEntry pinFeedbackCard(boolean pinned) {
        Context context = Appearance.localize(this);
        return new NotchEntry(PIN_FEEDBACK_CARD, null, context.getText(R.string.pin_title),
                context.getText(pinned ? R.string.pin_feedback_on : R.string.pin_feedback_off), null);
    }

    private boolean isPlayingLocked() {
        return notchLocked && ((primaryEntry != null && primaryEntry.isPlaying())
                || (secondaryEntry != null && secondaryEntry.isPlaying()));
    }

    private boolean isForegroundTrack(NotchEntry entry) {
        return entry != null && entry.canExpand() && isForegroundTrack(entry.media.track);
    }

    private boolean isForegroundTrack(NowPlaying.Track track) {
        return track != null && track.session.getPackageName().equals(foregroundApp);
    }

    private void updateLockedDescription() {
        if (Build.VERSION.SDK_INT >= 30 && open && surface != null) {
            surface.setStateDescription(wasPlayingLocked ? "Locked open" : null);
        }
    }

    private void schedulePinnedPlaybackCheck() {
        main.removeCallbacks(checkPinnedPlayback);
        if (screenInteractive && !showingSystemPopup() && notchLocked && ready) {
            main.postDelayed(checkPinnedPlayback, PINNED_PLAYBACK_CHECK_MS);
        }
    }

    private void checkPinnedPlayback() {
        if (!screenInteractive || showingSystemPopup() || !notchLocked || !ready) {
            return;
        }
        if (!closing) {
            boolean playingLocked = isPlayingLocked();
            if (!playingLocked && !NowPlaying.isPlayingFrom(this, foregroundApp)) {
                NowPlaying.Track track = NowPlaying.playingTrackOutside(this, foregroundApp);
                if (track != null) {
                    if (open && mediaNotch != null) {
                        showPinnedTrack(new NotchEntry(new NowPlaying.Snapshot(track, true, null)));
                    } else {
                        showPanel(track);
                    }
                    playingLocked = isPlayingLocked();
                }
            }
            if (wasPlayingLocked != playingLocked) {
                wasPlayingLocked = playingLocked;
                updateLockedDescription();
                if (playingLocked && transientEntry == null) {
                    NotchEntry temporary = primaryEntry.isPlaying() ? secondaryEntry : primaryEntry;
                    if (temporary != null) {
                        scheduleTransientTimeout(temporary);
                    }
                }
                restartIdleTimeout();
                log(playingLocked ? "Pinned playback resumed" : "Pinned playback stopped");
            }
        }
        schedulePinnedPlaybackCheck();
    }

    private void showPinnedTrack(NotchEntry entry) {
        if (prioritizedNotice && primaryEntry == transientEntry) {
            updatePriorityMusicChip(entry);
            return;
        }
        if (primaryEntry.canExpand() && primaryEntry.media.track.session.getSessionToken()
                .equals(entry.media.track.session.getSessionToken())) {
            return;
        }
        NotchEntry temporary = !primaryEntry.isMusicCard() ? primaryEntry
                : secondaryEntry != null && !secondaryEntry.isMusicCard() ? secondaryEntry : null;
        primaryEntry = entry;
        secondaryEntry = temporary;
        displayPrimary();
        if (temporary == null) {
            clearTransientTimeout();
            mediaNotch.clearChip();
        } else {
            mediaNotch.setChip(temporary, secondaryOnLeft, this::swapEntries);
            if (transientEntry != temporary) {
                scheduleTransientTimeout(temporary);
            }
        }
        handoff = false;
        restartIdleTimeout();
        log("Pinned track changed");
    }

    private void scheduleTransientTimeout(NotchEntry entry) {
        scheduleTransientTimeout(entry, false);
    }

    private void scheduleTransientTimeout(NotchEntry entry, boolean priority) {
        clearTransientTimeout();
        transientEntry = entry;
        prioritizedNotice = priority;
        long timeout = entry.isAppNotice() ? MainActivity.appNoticeDurationMs(this) : NOTCH_IDLE_MS;
        main.postDelayed(transientDismiss, timeout);
    }

    private void clearTransientTimeout() {
        main.removeCallbacks(transientDismiss);
        transientEntry = null;
        prioritizedNotice = false;
    }

    private void expireTransientEntry() {
        NotchEntry expired = transientEntry;
        boolean priority = prioritizedNotice;
        if (mediaNotch != null && mediaNotch.isSwapping()) {
            main.postDelayed(transientDismiss, 150);
            return;
        }
        clearTransientTimeout();
        if (!open || closing || (!priority && !isPlayingLocked()) || expired == null) {
            return;
        }
        if (expired == secondaryEntry) {
            secondaryEntry = null;
            mediaNotch.clearChip();
        } else if (expired == primaryEntry) {
            if (secondaryEntry == null) {
                closePanel("Temporary card expired");
            } else {
                swapEntries(true);
            }
        }
        restartIdleTimeout();
        log("Temporary Notch card expired");
    }

    private MediaPanel.PlayerCard playerAt(MotionEvent event) {
        if (!expanded || closing || mediaNotch == null || !mediaNotch.controlsReady()) {
            return null;
        }
        MediaPanel.PlayerCard player = mediaNotch.player();
        return player != null && player.canOpenAt(event.getRawX(), event.getRawY()) ? player : null;
    }

    private void openMusicApp(MediaPanel.PlayerCard card) {
        Rect visible = new Rect();
        if (!card.getLocalVisibleRect(visible)) {
            restartIdleTimeout();
            return;
        }
        ActivityOptions animation = ActivityOptions.makeScaleUpAnimation(card,
                visible.left, visible.top, visible.width(), visible.height());
        if (Build.VERSION.SDK_INT >= 34) {
            animation.setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
        }
        MediaController session = card.session();
        Bundle options = animation.toBundle();
        if (isPlayingLocked()) {
            if (startMusicApp(session, options)) {
                showHandle();
                log("Notch hidden for music app launch");
            } else {
                Toast.makeText(this, "Can't open the music app", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        closing = true;
        main.removeCallbacks(idleDismiss);
        FrameLayout panel = surface;
        Runnable finish = () -> {
            if (surface == panel) {
                showAfterClose();
            }
        };
        Runnable launch = () -> {
            if (!startMusicApp(session, options)) {
                removeMusicTransition();
                panel.setAlpha(1f);
                closing = false;
                Toast.makeText(this, "Can't open the music app", Toast.LENGTH_SHORT).show();
                restartIdleTimeout();
                return;
            }
            log("Music app launch requested: " + session.getPackageName());
            if (musicTransition == null) {
                panel.animate().alpha(0f).setDuration(190).withEndAction(finish).start();
            }
        };
        if (!startMusicTransition(card, visible, launch, finish)) {
            launch.run();
        }
    }

    private boolean startMusicTransition(MediaPanel.PlayerCard card, Rect visible,
            Runnable launch, Runnable finish) {
        MusicAppTransition transition;
        try {
            transition = new MusicAppTransition(card, visible);
        } catch (IllegalArgumentException unavailable) {
            // Some artwork can only be drawn on a hardware-accelerated canvas.
            return false;
        }
        WindowManager.LayoutParams layout = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        layout.setTitle("Droplet music app transition");
        if (Build.VERSION.SDK_INT >= 30) {
            layout.setFitInsetsTypes(0);
        }
        try {
            windows.addView(transition, layout);
        } catch (WindowManager.BadTokenException | WindowManager.InvalidDisplayException
                 | SecurityException unavailable) {
            return false;
        }
        FrameLayout panel = surface;
        musicTransition = transition;
        transition.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                transition.getViewTreeObserver().removeOnPreDrawListener(this);
                if (musicTransition == transition && surface == panel) {
                    panel.setAlpha(0f);
                    transition.play(launch, finish);
                }
                return true;
            }
        });
        return true;
    }

    private boolean startMusicApp(MediaController session, Bundle options) {
        String pkg = session.getPackageName();
        PendingIntent activity = session.getSessionActivity();
        if (activity != null && activity.isActivity() && pkg.equals(activity.getCreatorPackage())) {
            try {
                activity.send(this, 0, null, null, null, null, options);
                return true;
            } catch (PendingIntent.CanceledException | SecurityException unavailable) {
                log("Session activity unavailable: " + pkg);
            }
        }
        return startAppLauncher(pkg, options);
    }

    private boolean startAppLauncher(String pkg, Bundle options) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch != null) {
            try {
                startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), options);
                return true;
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                log("App launcher unavailable: " + pkg);
            }
        }
        return false;
    }

    private void openAppNotice(NotchEntry entry) {
        if (closing || showingSystemPopup() || getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            return;
        }
        ActivityOptions options = ActivityOptions.makeBasic();
        if (Build.VERSION.SDK_INT >= 34) {
            options.setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
        }
        PendingIntent target = NowPlaying.notificationContentIntent(entry.notificationKey);
        if (target != null) {
            try {
                target.send(this, 0, null, null, null, null, options.toBundle());
                showHandle();
                return;
            } catch (PendingIntent.CanceledException | SecurityException unavailable) {
                // Fall back to the app launcher if its original notification action expired.
            }
        }
        String pkg = entry.key.substring(NotchEntry.APP_NOTICE.length());
        if (startAppLauncher(pkg, options.toBundle())) {
            showHandle();
        } else {
            Toast.makeText(this, "Can't open the notification app", Toast.LENGTH_SHORT).show();
        }
    }

    private FrameLayout newSurface(String description) {
        FrameLayout frame = new FrameLayout(this) {
            private float gestureX;
            private float gestureY;
            private boolean trackSwipe;
            private MediaPanel.PlayerCard pressedCard;
            private boolean heldNotch;
            private final Runnable holdNotch = () -> {
                performLongClick();
                heldNotch = true;
                trackSwipe = false;
                singlePointer = false;
                pressedCard = null;
                restartIdleTimeout();
            };

            @Override protected void onDetachedFromWindow() {
                removeCallbacks(holdNotch);
                super.onDetachedFromWindow();
            }

            @Override public boolean onInterceptTouchEvent(MotionEvent event) {
                if (mediaNotch != null && expanded) {
                    if (closing || !mediaNotch.controlsReady()) {
                        return true;
                    }
                    float upward = gestureY - event.getRawY();
                    if (trackSwipe && event.getActionMasked() == MotionEvent.ACTION_MOVE
                            && upward >= dp(12) && upward > Math.abs(event.getRawX() - gestureX)) {
                        handleUpwardSwipe(this);
                        return true;
                    }
                }
                return super.onInterceptTouchEvent(event);
            }

            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                if (showingSystemPopup()) {
                    return true;
                }
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_OUTSIDE) {
                    collapseControlsFromOutside(this);
                    return true;
                }
                int slop = ViewConfiguration.get(StatusBarGestureService.this).getScaledTouchSlop();
                boolean moved = Math.abs(event.getRawX() - gestureX) >= slop
                        || Math.abs(event.getRawY() - gestureY) >= slop;
                if (action == MotionEvent.ACTION_DOWN) {
                    heldNotch = false;
                }
                if (action != MotionEvent.ACTION_MOVE || moved) {
                    removeCallbacks(holdNotch);
                }
                if (heldNotch) {
                    if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                        cancelTouch(event);
                        restartIdleTimeout();
                    }
                    return true;
                }
                if (mediaNotch != null && mediaNotch.isSwapping()) {
                    return true;
                }
                if (action == MotionEvent.ACTION_DOWN) {
                    if (expanded && mediaNotch != null && !mediaNotch.containsPanel(event.getX(), event.getY())) {
                        trackSwipe = false;
                        singlePointer = false;
                        pressedCard = null;
                        collapseControlsFromOutside(this);
                        return true;
                    }
                    gestureX = event.getRawX();
                    gestureY = event.getRawY();
                    trackSwipe = true;
                    pressedCard = playerAt(event);
                    if (open && !closing && mediaNotch != null && (!expanded || pressedCard != null)
                            && mediaNotch.containsPrimary(event.getX(), event.getY())) {
                        postDelayed(holdNotch, ViewConfiguration.getLongPressTimeout());
                    }
                } else if (action == MotionEvent.ACTION_POINTER_DOWN
                        || action == MotionEvent.ACTION_CANCEL) {
                    trackSwipe = false;
                    pressedCard = null;
                }
                if (pressedCard != null && (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP)) {
                    if (moved) {
                        pressedCard = null;
                    } else if (action == MotionEvent.ACTION_UP && pressedCard == playerAt(event)) {
                        MediaPanel.PlayerCard card = pressedCard;
                        pressedCard = null;
                        // Cancel the old touch target before opening the app.
                        cancelTouch(event);
                        openMusicApp(card);
                        return true;
                    }
                }
                if (action == MotionEvent.ACTION_DOWN && surface == this) {
                    main.removeCallbacks(idleDismiss);
                }
                boolean handled = super.dispatchTouchEvent(event);
                if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)
                        && surface == this) {
                    restartIdleTimeout();
                }
                return handled;
            }

            private void cancelTouch(MotionEvent event) {
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
            }
        };
        frame.setContentDescription(description);
        frame.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        frame.setOnClickListener(view -> {
            if (!open) {
                showPanel(null);
            } else if (primaryEntry != null && primaryEntry.notificationKey != null) {
                openAppNotice(primaryEntry);
            } else if (!expanded && canExpand) {
                showControls();
            } else if (!isPlayingLocked()) {
                closePanel("Tap");
            }
        });
        frame.setOnTouchListener(this::handleTouch);
        return frame;
    }

    private boolean handleTouch(View view, MotionEvent event) {
        if (closing) {
            return true;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                main.removeCallbacks(idleDismiss);
                downX = event.getRawX();
                downY = event.getRawY();
                singlePointer = true;
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                singlePointer = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (singlePointer && isDownward(event, 10)) {
                    handleDownwardSwipe(view);
                } else if (singlePointer && open && isUpward(event, 12)) {
                    handleUpwardSwipe(view);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                // Some Huawei builds transfer a status-bar swipe before ACTION_UP.
                if (singlePointer && isDownward(event, 6)) {
                    handleDownwardSwipe(view);
                } else if (singlePointer && open && isUpward(event, 6)) {
                    handleUpwardSwipe(view);
                }
                singlePointer = false;
                restartIdleTimeout();
                return true;
            case MotionEvent.ACTION_UP:
                if (singlePointer) {
                    float dx = Math.abs(event.getRawX() - downX);
                    float dy = event.getRawY() - downY;
                    if (dy >= dp(28) && dy > dx) {
                        handleDownwardSwipe(view);
                    } else if (open && dy <= -dp(28) && -dy > dx) {
                        handleUpwardSwipe(view);
                    } else if (dx < ViewConfiguration.get(this).getScaledTouchSlop()
                            && Math.abs(dy) < ViewConfiguration.get(this).getScaledTouchSlop()) {
                        view.performClick();
                    }
                }
                restartIdleTimeout();
                return true;
            default:
                return true;
        }
    }

    private boolean isDownward(MotionEvent event, int thresholdDp) {
        float dy = event.getRawY() - downY;
        float dx = Math.abs(event.getRawX() - downX);
        return dy >= dp(thresholdDp) && dy > dx;
    }

    private boolean isUpward(MotionEvent event, int thresholdDp) {
        float dy = downY - event.getRawY();
        float dx = Math.abs(event.getRawX() - downX);
        return dy >= dp(thresholdDp) && dy > dx;
    }

    private void handleUpwardSwipe(View source) {
        singlePointer = false;
        main.post(() -> {
            if (surface == source) {
                if (isPlayingLocked()) {
                    collapseNotchControls();
                } else {
                    closePanel("Upward swipe");
                }
            }
        });
    }

    private void restartIdleTimeout() {
        main.removeCallbacks(idleDismiss);
        if (open && !closing && !prioritizedNotice
                && (!isPlayingLocked() || expanded)) {
            long timeout = handoff ? HANDOFF_IDLE_MS : NOTCH_IDLE_MS;
            if (primaryEntry.isAppNotice() || (secondaryEntry != null && secondaryEntry.isAppNotice())) {
                timeout = MainActivity.appNoticeDurationMs(this);
            }
            main.postDelayed(idleDismiss, timeout);
        }
    }

    private void onIdleTimeout() {
        if (isPlayingLocked()) {
            collapseNotchControls();
        } else {
            closePanel("Idle timeout");
        }
    }

    private void closePanel(String reason) {
        closePanel(reason, false);
    }

    private void closePanel(String reason, boolean openingMusicApp) {
        if (!open || closing) {
            return;
        }
        closing = true;
        main.removeCallbacks(idleDismiss);
        FrameLayout panel = surface;
        Runnable finish = () -> {
            if (surface == panel) {
                showAfterClose();
                log("Panel closed: " + reason);
            }
        };
        if (openingMusicApp) {
            mediaNotch.slideOutToMusicApp(finish);
        } else {
            mediaNotch.dismiss(finish);
        }
    }

    private void showAfterClose() {
        NotchEntry pencilEntry = pendingPencil;
        if (pencilEntry != null) {
            showPanel(null, pencilEntry);
        } else {
            showHandle();
        }
        showPendingAppNotice();
    }

    private void handleDownwardSwipe(View source) {
        singlePointer = false;
        main.post(() -> {
            if (surface != source) {
                return;
            }
            if (open) {
                openNotifications();
            } else {
                showPanel(null, null, true);
            }
        });
    }

    private void openNotifications() {
        log("Notification shade requested, opened=" + performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS));
    }

    private boolean addSurface(FrameLayout frame, int width, int height) {
        WindowManager.LayoutParams layout = new WindowManager.LayoutParams(
                width, height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        layout.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        layout.setTitle("Droplet status bar gestures");
        if (Build.VERSION.SDK_INT >= 30) {
            layout.setFitInsetsTypes(0);
        }
        try {
            if (showingSystemPopup()) {
                frame.setVisibility(View.INVISIBLE);
            }
            windows.addView(frame, layout);
            surface = frame;
            return true;
        } catch (WindowManager.BadTokenException | WindowManager.InvalidDisplayException
                 | SecurityException error) {
            Log.w("DropletGestures", "System rejected the gesture window", error);
            return false;
        }
    }

    private void removeSurface() {
        cancelPopupMotion();
        if (styleMotion != null) {
            styleMotion.cancel();
            styleMotion = null;
        }
        main.removeCallbacks(idleDismiss);
        main.removeCallbacks(checkPinnedPlayback);
        clearTransientTimeout();
        open = false;
        expanded = false;
        canExpand = false;
        handoff = false;
        wasPlayingLocked = false;
        closing = false;
        mediaNotch = null;
        primaryEntry = null;
        secondaryEntry = null;
        secondaryOnLeft = false;
        pendingPencil = null;
        removeMusicTransition();
        if (surface != null) {
            FrameLayout previous = surface;
            surface = null;
            previous.animate().cancel();
            windows.removeViewImmediate(previous);
        }
    }

    private void removeMusicTransition() {
        if (musicTransition != null) {
            MusicAppTransition transition = musicTransition;
            musicTransition = null;
            windows.removeViewImmediate(transition);
        }
    }

    private int dockTopOffset(IslandNotification.Style style) {
        return style == IslandNotification.Style.ISLAND ? dp(MainActivity.islandGap(this)) : 0;
    }

    private int dockDensityDpi() {
        return Math.round(getResources().getConfiguration().densityDpi * MainActivity.dockSize(this) / 100f);
    }

    private int dockDp(int value) {
        return Math.round(value * (dockDensityDpi() / 160f));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void log(String message) {
        Log.i("DropletGestures", message);
        int detailStart = message.indexOf(": ");
        DiagLog.record(detailStart < 0 ? message : message.substring(0, detailStart));
    }
}
