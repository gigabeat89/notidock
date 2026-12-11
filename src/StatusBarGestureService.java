package local.droplet.poc;

import android.accessibilityservice.AccessibilityService;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.app.ActivityOptions;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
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
import android.view.WindowManager;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;
import android.view.accessibility.AccessibilityEvent;
import android.widget.FrameLayout;

import java.util.HashMap;
import java.util.Map;

import local.droplet.island.IslandNotification;

public final class StatusBarGestureService extends AccessibilityService {
    private static final int HANDLE_HEIGHT_DP = 28;
    private static final float HANDLE_WIDTH_FRACTION = 0.8f;
    private static final int PANEL_WIDTH_DP = 300;
    private static final int NOTCH_WIDTH_DP = 255;
    private static final int NOTCH_HEIGHT_DP = 49;
    private static final int NOTCH_CONTROLS_WIDTH_DP = 340;
    private static final int ISLAND_HEIGHT_DP = 78;
    private static final int EMPTY_NOTCH_HEIGHT_DP = 18;
    private static final int EMPTY_NOTCH_WIDTH_DP = 112;
    private static final long NOTCH_IDLE_MS = 5000L;
    private static final long HANDOFF_IDLE_MS = 3550L;
    private static final long PINNED_PLAYBACK_CHECK_MS = 650L;
    private static final String HUAWEI_AUDIO_ACCESSORY = "com.huawei.audioaccessorymanager";
    private static final String HUAWEI_HEADPHONE_POPUP = "com.huawei.audionearby.mvp.view.NearbyActivity";
    private static final long HEADPHONE_POPUP_EXIT_MS = 350L;
    private static final long HEADPHONE_POPUP_FALLBACK_MS = 8000L;

    private static StatusBarGestureService connected;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable idleDismiss = this::onIdleTimeout;
    private final Runnable transientDismiss = this::expireTransientEntry;
    private final Runnable checkPinnedPlayback = this::checkPinnedPlayback;
    private final Runnable resumeAfterHeadphonePopup = this::resumeAfterHeadphonePopup;
    private WindowManager windows;
    private FrameLayout surface;
    private ObjectAnimator pencilPopupSlide;
    private View emptyNotchCue;
    private NotchExpansion mediaNotch;
    private NotchEntry primaryEntry;
    private NotchEntry secondaryEntry;
    private boolean secondaryOnLeft;
    private NotchEntry pendingPencil;
    private NotchEntry transientEntry;
    private LinearLayout mediaCards;
    private MusicAppTransition musicTransition;
    private boolean open;
    private boolean expanded;
    private boolean handoff;
    private boolean canExpand;
    private String foregroundApp;
    private final Map<String, Long> lastOpened = new HashMap<>();
    private boolean notch;
    private boolean headphonePopup;
    private boolean pencilPopup;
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

    static boolean showPencil(int batteryLevel) {
        return connected != null && connected.showPencilEntry(new NotchEntry(batteryLevel));
    }

    static void trackChanged(NowPlaying.Track track) {
        if (connected != null) {
            connected.showTrackChange(track);
        }
    }

    private void showTrackChange(NowPlaying.Track track) {
        if (notchLocked || showingSystemPopup() || surface == null || closing || isForegroundTrack(track)
                || MainActivity.selectedStyle(this) != IslandNotification.Style.NOTCH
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
        return headphonePopup || pencilPopup;
    }

    private void updateSystemPopupVisibility(boolean animatePencil) {
        boolean hide = showingSystemPopup();
        if (musicTransition != null) {
            musicTransition.setVisibility(hide ? View.INVISIBLE : View.VISIBLE);
        }
        FrameLayout panel = surface;
        if (panel != null) {
            if (animatePencil && !headphonePopup && (mediaNotch != null || emptyNotchCue != null)
                    && (hide ? panel.getVisibility() == View.VISIBLE : !closing)) {
                slideForPencilPopup(panel, hide);
            } else {
                if (pencilPopupSlide != null) {
                    cancelPencilPopupSlide();
                    panel.setTranslationY(0f);
                }
                panel.setVisibility(hide ? View.INVISIBLE : View.VISIBLE);
            }
        }
        schedulePinnedPlaybackCheck();
    }

    private void slideForPencilPopup(FrameLayout panel, boolean hide) {
        cancelPencilPopupSlide();
        float aboveScreen = -Math.max(dp(NOTCH_HEIGHT_DP), panel.getHeight());
        if (panel.getVisibility() != View.VISIBLE) {
            panel.setTranslationY(aboveScreen);
            panel.setVisibility(View.VISIBLE);
        }
        pencilPopupSlide = ObjectAnimator.ofFloat(panel, View.TRANSLATION_Y, hide ? aboveScreen : 0f);
        pencilPopupSlide.setDuration(hide ? 85L : 210L);
        pencilPopupSlide.setInterpolator(hide ? new DecelerateInterpolator(1.8f)
                : new AccelerateDecelerateInterpolator());
        pencilPopupSlide.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                pencilPopupSlide = null;
                if (hide) {
                    panel.setVisibility(View.INVISIBLE);
                    panel.setTranslationY(0f);
                    log("NotiDock slid above Huawei pencil popup");
                }
            }
        });
        pencilPopupSlide.start();
    }

    private void cancelPencilPopupSlide() {
        if (pencilPopupSlide != null) {
            pencilPopupSlide.removeAllListeners();
            pencilPopupSlide.cancel();
            pencilPopupSlide = null;
        }
    }

    private void refreshWifiDirect() {
        NotchEntry entry = WifiDirectStatus.current(this);
        if (entry == null) {
            wifiDirectShown = false;
            removeStatusEntry(WifiDirectStatus.PACKAGE, "Wi-Fi Direct disconnected");
        } else if (!wifiDirectShown && surface != null
                && !getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            wifiDirectShown = offerEntry(entry) || showPanel(null, entry);
        }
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
        if (MainActivity.selectedStyle(this) != IslandNotification.Style.NOTCH
                || surface == null || getSystemService(KeyguardManager.class).isKeyguardLocked()) {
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
                main.removeCallbacks(resumeAfterHeadphonePopup);
                headphonePopup = false;
                removeSurface();
            } else {
                showHandleWhenUnlocked();
                refreshWifiDirect();
            }
        }
    };

    @Override
    protected void onServiceConnected() {
        windows = getSystemService(WindowManager.class);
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
        Log.i("DropletGestures", "Connected");
        showHandleWhenUnlocked();
        refreshWifiDirect();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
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
        String previous = foregroundApp;
        foregroundApp = pkg;
        if (!pkg.equals(previous)) {
            lastOpened.put(pkg, SystemClock.elapsedRealtime());
            if (notch && (isForegroundTrack(primaryEntry) || isForegroundTrack(secondaryEntry))
                    && musicTransition == null) {
                showHandle();
                log("Notch hidden in music app");
            } else {
                schedulePinnedPlaybackCheck();
            }
        }
        if (previous == null || previous.equals(pkg) || surface == null) {
            return;
        }
        main.postDelayed(() -> {
            if (showingSystemPopup() || !pkg.equals(foregroundApp) || surface == null
                    || MainActivity.selectedStyle(this) != IslandNotification.Style.NOTCH) {
                return;
            }
            NowPlaying.Track track = NowPlaying.playingFrom(this, previous);
            if (track != null) {
                if (!open) {
                    showPanel(track);
                    log("Media handoff");
                } else {
                    offerEntry(new NotchEntry(new NowPlaying.Snapshot(track, true, null)));
                }
            }
        }, 120);
    }

    private void hideForHeadphonePopup() {
        if (!headphonePopup) {
            headphonePopup = true;
            updateSystemPopupVisibility(false);
            log("Droplet hidden for Huawei headphone popup");
        }
        main.removeCallbacks(resumeAfterHeadphonePopup);
        main.postDelayed(resumeAfterHeadphonePopup, HEADPHONE_POPUP_FALLBACK_MS);
    }

    private void resumeAfterHeadphonePopup() {
        headphonePopup = false;
        updateSystemPopupVisibility(false);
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
        removeSurface();
        if (listeningForScreen) {
            unregisterReceiver(screen);
            unregisterReceiver(wifiDirectChanges);
            listeningForScreen = false;
        }
        super.onDestroy();
    }

    private void showHandleWhenUnlocked() {
        if (surface == null && getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            showHandle();
        }
    }

    private void showHandle() {
        removeSurface();
        FrameLayout handle = newSurface("Open NotiDock");
        handle.setBackgroundColor(Color.TRANSPARENT);
        addSurface(handle, Math.round(panelWidth() * HANDLE_WIDTH_FRACTION), HANDLE_HEIGHT_DP);
        schedulePinnedPlaybackCheck();
    }

    private void showPanel(NowPlaying.Track departingTrack) {
        showPanel(departingTrack, null);
    }

    private boolean showPanel(NowPlaying.Track departingTrack, NotchEntry statusEntry) {
        IslandNotification.Style style = MainActivity.selectedStyle(this);
        NowPlaying.Snapshot snapshot = statusEntry != null ? null : departingTrack == null
                ? NowPlaying.current(this, lastOpened)
                : new NowPlaying.Snapshot(departingTrack, true, null);
        if (snapshot != null && snapshot.track == null && snapshot.recording == null) {
            statusEntry = WifiDirectStatus.current(this);
        }
        if (style == IslandNotification.Style.NOTCH && snapshot != null && isForegroundTrack(snapshot.track)) {
            return true;
        }
        if (style == IslandNotification.Style.NOTCH && !open && surface != null
                && statusEntry == null && snapshot != null && snapshot.hasAccess && MediaPanel.height(snapshot) == 0) {
            playEmptyNotchCue();
            return true;
        }
        removeSurface();
        FrameLayout panel = newSurface("NotiDock. Tap for controls or swipe down for system notifications.");
        int height = style == IslandNotification.Style.NOTCH ? NOTCH_HEIGHT_DP : ISLAND_HEIGHT_DP;
        notch = style == IslandNotification.Style.NOTCH;
        if (notch) {
            primaryEntry = statusEntry == null ? new NotchEntry(snapshot) : statusEntry;
            canExpand = primaryEntry.canExpand();
            int displayWidth = getResources().getDisplayMetrics().widthPixels;
            int lane = Math.min(dp(64), displayWidth / 7);
            int expandedWidth = Math.min(dp(NOTCH_CONTROLS_WIDTH_DP), displayWidth - 2 * lane);
            mediaNotch = new NotchExpansion(this, primaryEntry, Math.min(panelWidth(), expandedWidth),
                    dp(NOTCH_HEIGHT_DP), expandedWidth, maximumPanelHeight(), lane);
            panel.addView(mediaNotch, new FrameLayout.LayoutParams(-1, -1));
            panel.setHapticFeedbackEnabled(false);
            panel.setOnLongClickListener(this::toggleNotchLock);
        }
        // Reserve both sides up front to keep the primary card centered during a swap.
        int windowWidth = mediaNotch == null ? panelWidth() : mediaNotch.windowWidth();
        if (!addSurface(panel, windowWidth, height)) {
            showHandle();
            return false;
        }
        open = true;
        handoff = departingTrack != null || statusEntry != null;
        log(statusEntry == null ? "Panel opened" : "Status panel opened: " + statusEntry.key);
        if (mediaNotch != null) {
            mediaNotch.reveal(handoff);
        } else if (statusEntry != null) {
            primaryEntry = statusEntry;
            IslandNotification.showStatusPanel(panel, statusEntry.art, statusEntry.label(),
                    statusEntry.message, null, style);
        } else {
            NowPlaying.Track track = snapshot.summary();
            canExpand = track.session != null || snapshot.recording != null;
            CharSequence title = snapshot.recording != null ? "Screen recording" : track.title;
            CharSequence detail = snapshot.recording != null ? "Tap for recording status" : track.detail;
            IslandNotification.showMediaPanel(panel,
                    track.artwork == null ? getDrawable(R.drawable.ic_now_playing) : track.artwork,
                    title, detail, track.playing ? new PlayingEqualizer() : null, style, handoff);
        }
        restartIdleTimeout();
        wasPlayingLocked = isPlayingLocked();
        updateLockedDescription();
        schedulePinnedPlaybackCheck();
        return true;
    }

    private void playEmptyNotchCue() {
        if (emptyNotchCue != null) {
            return;
        }
        FrameLayout handle = surface;
        View cue = new View(this);
        emptyNotchCue = cue;
        cue.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        float radius = dp(13);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(Color.BLACK);
        shape.setCornerRadii(new float[] {0, 0, 0, 0, radius, radius, radius, radius});
        cue.setBackground(shape);

        int height = dp(EMPTY_NOTCH_HEIGHT_DP);
        cue.setTranslationY(-height);
        handle.addView(cue, new FrameLayout.LayoutParams(dp(EMPTY_NOTCH_WIDTH_DP), height,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        cue.animate().translationY(0f).setDuration(160)
                .setInterpolator(new DecelerateInterpolator(1.6f))
                .withEndAction(() -> cue.animate().translationY(-height).scaleX(0.55f)
                        .setDuration(220).setInterpolator(new PathInterpolator(0.32f, 0f, 0.5f, 1f))
                        .withEndAction(() -> {
                            handle.removeView(cue);
                            emptyNotchCue = null;
                        }).start())
                .start();
        log("Empty Notch cue");
    }

    private boolean offerEntry(NotchEntry entry) {
        if (!open || closing || mediaNotch == null) {
            return false;
        }
        if (isForegroundTrack(entry)) {
            return true;
        }
        if (notchLocked && entry.isPlaying()) {
            showPinnedTrack(entry);
            return true;
        }
        if (primaryEntry.key.equals(entry.key)) {
            if (NotchEntry.PENCIL.equals(entry.key)) {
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
        swapEntries(false);
    }

    private void swapEntries(boolean removeOutgoing) {
        if (closing || mediaNotch == null || mediaNotch.isSwapping() || secondaryEntry == null) {
            return;
        }
        NotchEntry outgoing = primaryEntry;
        outgoing.expanded = false;
        primaryEntry = secondaryEntry;
        primaryEntry.expanded = false;
        secondaryEntry = outgoing;
        secondaryOnLeft = !secondaryOnLeft;
        expanded = false;
        canExpand = primaryEntry.canExpand();
        mediaNotch.swap(primaryEntry, outgoing, secondaryOnLeft, this::swapEntries, () -> {
            resizeNotch(dp(NOTCH_HEIGHT_DP));
            if (removeOutgoing && secondaryEntry == outgoing) {
                secondaryEntry = null;
                mediaNotch.clearChip();
            }
        });
        surface.setContentDescription(primaryEntry.label());
        restartIdleTimeout();
        log("Primary card: " + primaryEntry.key + ", secondary side=" + (secondaryOnLeft ? "left" : "right"));
    }

    private void displayPrimary() {
        expanded = primaryEntry.expanded;
        canExpand = primaryEntry.canExpand();
        mediaNotch.setEntry(primaryEntry);
        resizeNotch(expanded ? mediaNotch.expandedHeight() : dp(NOTCH_HEIGHT_DP));
        surface.setContentDescription(primaryEntry.label());
    }

    private void resizeNotch(int height) {
        WindowManager.LayoutParams layout = (WindowManager.LayoutParams) surface.getLayoutParams();
        int outsideTouch = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        int flags = expanded ? layout.flags | outsideTouch : layout.flags & ~outsideTouch;
        if (layout.height != height || layout.flags != flags) {
            layout.height = height;
            layout.flags = flags;
            windows.updateViewLayout(surface, layout);
        }
    }

    private LinearLayout mediaStack(NowPlaying.Snapshot snapshot, int compactWidth) {
        LinearLayout stack = new LinearLayout(this);
        stack.setOrientation(LinearLayout.VERTICAL);
        MediaPanel.populate(stack, snapshot, compactWidth);
        return stack;
    }

    private int maximumPanelHeight() {
        return Math.max(dp(MediaPanel.RECORDING_HEIGHT),
                getResources().getDisplayMetrics().heightPixels - dp(24));
    }

    private void showControls() {
        if (mediaNotch != null) {
            expanded = true;
            expandNotch();
        } else {
            NowPlaying.Snapshot snapshot = NowPlaying.current(this, lastOpened);
            int contentHeight = MediaPanel.height(snapshot);
            if (contentHeight == 0) {
                closePanel("No active cards");
                return;
            }
            int visibleHeight = Math.min(contentHeight,
                    (int) (maximumPanelHeight() / getResources().getDisplayMetrics().density));
            LinearLayout stack = mediaStack(snapshot, 0);
            View controls = stack;
            if (contentHeight > visibleHeight) {
                ScrollView scroll = new ScrollView(this);
                scroll.addView(controls);
                controls = scroll;
            }
            int width = Math.min(dp(356), getResources().getDisplayMetrics().widthPixels);
            removeSurface();
            FrameLayout panel = newSurface("NotiDock controls");
            panel.addView(controls, new FrameLayout.LayoutParams(-1, -1));
            if (!addSurface(panel, width, visibleHeight)) {
                showHandle();
                return;
            }
            expanded = true;
            resizeNotch(dp(visibleHeight));
            mediaCards = stack;
            panel.setTranslationY(-dp(22));
            panel.setAlpha(0f);
            panel.animate().translationY(0f).alpha(1f).setDuration(200)
                    .setInterpolator(new DecelerateInterpolator()).start();
        }
        open = true;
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
        mediaNotch.collapse(() -> resizeNotch(dp(NOTCH_HEIGHT_DP)));
        log("Controls collapsed");
    }

    private void collapseControlsFromOutside(View source) {
        if (surface != source || !expanded || closing) {
            return;
        }
        if (mediaNotch != null) {
            collapseNotchControls();
            restartIdleTimeout();
        } else {
            showPanel(null);
        }
    }

    private boolean toggleNotchLock(View panel) {
        if (surface != panel || !open || closing || mediaNotch == null || mediaNotch.isSwapping()
                || !primaryEntry.isPlaying()) {
            return false;
        }
        notchLocked = !notchLocked;
        wasPlayingLocked = notchLocked;
        updateLockedDescription();
        if (notchLocked && secondaryEntry != null) {
            scheduleTransientTimeout(secondaryEntry);
        } else if (!notchLocked) {
            clearTransientTimeout();
        }
        mediaNotch.animatePress();
        mediaNotch.showPinFeedback(notchLocked);
        restartIdleTimeout();
        schedulePinnedPlaybackCheck();
        log(notchLocked ? "Notch locked" : "Notch unlocked");
        return true;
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
        if (!showingSystemPopup() && notchLocked && surface != null
                && MainActivity.selectedStyle(this) == IslandNotification.Style.NOTCH) {
            main.postDelayed(checkPinnedPlayback, PINNED_PLAYBACK_CHECK_MS);
        }
    }

    private void checkPinnedPlayback() {
        if (showingSystemPopup() || !notchLocked || surface == null
                || MainActivity.selectedStyle(this) != IslandNotification.Style.NOTCH) {
            return;
        }
        if (!closing) {
            boolean playingLocked = isPlayingLocked();
            if (!playingLocked) {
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
        if (primaryEntry.canExpand() && primaryEntry.media.track.session.getSessionToken()
                .equals(entry.media.track.session.getSessionToken())) {
            return;
        }
        NotchEntry temporary = !primaryEntry.canExpand() ? primaryEntry
                : secondaryEntry != null && !secondaryEntry.canExpand() ? secondaryEntry : null;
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
        clearTransientTimeout();
        transientEntry = entry;
        main.postDelayed(transientDismiss, NOTCH_IDLE_MS);
    }

    private void clearTransientTimeout() {
        main.removeCallbacks(transientDismiss);
        transientEntry = null;
    }

    private void expireTransientEntry() {
        NotchEntry expired = transientEntry;
        if (mediaNotch != null && mediaNotch.isSwapping()) {
            main.postDelayed(transientDismiss, 150);
            return;
        }
        clearTransientTimeout();
        if (!open || closing || !isPlayingLocked() || expired == null) {
            return;
        }
        if (expired == secondaryEntry) {
            secondaryEntry = null;
            mediaNotch.clearChip();
        } else if (expired == primaryEntry) {
            swapEntries(true);
        }
        log("Temporary Notch card expired");
    }

    private MediaPanel.PlayerCard playerAt(MotionEvent event) {
        if (!expanded || closing) {
            return null;
        }
        if (mediaNotch != null) {
            MediaPanel.PlayerCard player = mediaNotch.player();
            return mediaNotch.controlsReady() && player != null
                    && player.canOpenAt(event.getRawX(), event.getRawY()) ? player : null;
        }
        if (mediaCards == null) {
            return null;
        }
        for (int i = 0; i < mediaCards.getChildCount(); i++) {
            View row = mediaCards.getChildAt(i);
            if (row instanceof MediaPanel.PlayerCard) {
                MediaPanel.PlayerCard player = (MediaPanel.PlayerCard) row;
                if (player.canOpenAt(event.getRawX(), event.getRawY())) {
                    return player;
                }
            }
        }
        return null;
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
        if (open && (notch || primaryEntry != null) && !closing && (!isPlayingLocked() || expanded)) {
            main.postDelayed(idleDismiss, handoff ? HANDOFF_IDLE_MS : NOTCH_IDLE_MS);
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
        if (mediaNotch != null) {
            mediaNotch.dismiss(finish);
        } else if (expanded) {
            panel.animate().translationY(-dp(22)).alpha(0f).setDuration(150)
                    .withEndAction(finish).start();
        } else {
            IslandNotification.hideStatusPanel(panel, finish);
        }
    }

    private void showAfterClose() {
        NotchEntry pencilEntry = pendingPencil;
        if (pencilEntry != null && MainActivity.selectedStyle(this) == IslandNotification.Style.NOTCH) {
            showPanel(null, pencilEntry);
        } else {
            showHandle();
        }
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
                showPanel(null);
            }
        });
    }

    private void openNotifications() {
        if (isPlayingLocked()) {
            collapseNotchControls();
        } else {
            showHandle();
        }
        log("Notification shade requested, opened=" + performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS));
    }

    private boolean addSurface(FrameLayout frame, int width, int heightDp) {
        WindowManager.LayoutParams layout = new WindowManager.LayoutParams(
                width, dp(heightDp),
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
        cancelPencilPopupSlide();
        main.removeCallbacks(idleDismiss);
        main.removeCallbacks(checkPinnedPlayback);
        clearTransientTimeout();
        if (emptyNotchCue != null) {
            emptyNotchCue.animate().cancel();
            emptyNotchCue = null;
        }
        open = false;
        expanded = false;
        canExpand = false;
        handoff = false;
        notch = false;
        wasPlayingLocked = false;
        closing = false;
        mediaNotch = null;
        primaryEntry = null;
        secondaryEntry = null;
        secondaryOnLeft = false;
        pendingPencil = null;
        mediaCards = null;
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

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private int panelWidth() {
        int width = MainActivity.selectedStyle(this) == IslandNotification.Style.NOTCH
                ? NOTCH_WIDTH_DP : PANEL_WIDTH_DP;
        return Math.min(dp(width), getResources().getDisplayMetrics().widthPixels);
    }

    private void log(String message) {
        Log.i("DropletGestures", message);
    }
}
