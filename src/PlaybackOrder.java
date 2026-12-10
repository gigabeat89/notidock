package local.droplet.poc;

import android.content.res.ColorStateList;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.widget.ImageButton;

import java.util.EnumSet;
import java.util.Locale;

final class PlaybackOrder {
    private static final long REPEAT_ACK_MS = 1100L;
    private static final long SHUFFLE_ACK_MS = 2500L;

    private enum RepeatMode {
        OFF(R.drawable.ic_media_repeat, "Repeat off"),
        ONE(R.drawable.ic_media_repeat_one, "Repeat one"),
        ALL(R.drawable.ic_media_repeat, "Repeat all");

        final int icon;
        final String label;

        RepeatMode(int icon, String label) {
            this.icon = icon;
            this.label = label;
        }
    }

    private static final class Actions {
        PlaybackState.CustomAction repeat;
        PlaybackState.CustomAction shuffle;
        RepeatMode repeatMode = RepeatMode.OFF;
        boolean shuffled;

        Actions(PlaybackState state) {
            if (state == null) {
                return;
            }
            for (PlaybackState.CustomAction action : state.getCustomActions()) {
                switch (action.getName().toString().trim().toLowerCase(Locale.ROOT)) {
                    case "repeat one":
                    case "repeat 1":
                        repeat = action;
                        repeatMode = RepeatMode.ONE;
                        break;
                    case "repeat all":
                    case "repeat on":
                        repeat = action;
                        repeatMode = RepeatMode.ALL;
                        break;
                    case "repeat":
                    case "repeat off":
                        repeat = action;
                        repeatMode = RepeatMode.OFF;
                        break;
                    case "shuffle all":
                    case "shuffle on":
                        shuffle = action;
                        shuffled = true;
                        break;
                    case "shuffle":
                    case "shuffle off":
                        shuffle = action;
                        shuffled = false;
                        break;
                }
            }
        }

    }

    private final MediaController session;
    private final ImageButton repeatButton;
    private final ImageButton shuffleButton;
    private final Handler main;
    private final int activeTint;
    private final int mutedTint;
    private final EnumSet<RepeatMode> attemptedRepeatModes = EnumSet.noneOf(RepeatMode.class);
    private final Runnable repeatTimeout = this::onRepeatTimeout;
    private final Runnable shuffleTimeout = this::onShuffleTimeout;
    private RepeatMode repeatTarget;
    private RepeatMode awaitingRepeat;
    private RepeatMode repeatAfterOff;
    private int queuedRepeatTaps;
    private Boolean shuffleTarget;
    private Boolean sentShuffleTarget;
    private RepeatMode displayedRepeat;
    private Boolean displayedShuffle;
    private boolean repeatAvailable;
    private boolean shuffleAvailable;

    PlaybackOrder(MediaController session, ImageButton repeatButton, ImageButton shuffleButton,
            Handler main, int activeTint, int mutedTint) {
        this.session = session;
        this.repeatButton = repeatButton;
        this.shuffleButton = shuffleButton;
        this.main = main;
        this.activeTint = activeTint;
        this.mutedTint = mutedTint;
        repeatButton.setOnClickListener(view -> {
            queuedRepeatTaps++;
            refresh(session.getPlaybackState());
        });
        shuffleButton.setOnClickListener(view -> {
            Actions actions = new Actions(session.getPlaybackState());
            shuffleTarget = !desiredShuffle(actions);
            updateShuffle(actions);
        });
    }

    void refresh(PlaybackState state) {
        Actions actions = new Actions(state);
        updateRepeat(actions);
        updateShuffle(actions);
    }

    void cancel() {
        queuedRepeatTaps = 0;
        clearRepeat();
        clearShuffle();
    }

    private void clearRepeat() {
        main.removeCallbacks(repeatTimeout);
        repeatTarget = null;
        awaitingRepeat = null;
        attemptedRepeatModes.clear();
    }

    private void clearShuffle() {
        main.removeCallbacks(shuffleTimeout);
        shuffleTarget = null;
        sentShuffleTarget = null;
    }

    private void updateRepeat(Actions actions) {
        if (actions.repeat == null) {
            queuedRepeatTaps = 0;
            clearRepeat();
        }
        if (repeatTarget != null) {
            advanceRepeat(actions);
        }
        if (repeatTarget == null && queuedRepeatTaps > 0) {
            queuedRepeatTaps--;
            switch (actions.repeatMode) {
                case OFF:
                    repeatTarget = RepeatMode.ONE;
                    break;
                case ONE:
                    repeatTarget = RepeatMode.ALL;
                    break;
                case ALL:
                    repeatTarget = RepeatMode.OFF;
                    break;
            }
            advanceRepeat(actions);
        }
        if (repeatTarget == null) {
            renderRepeat(actions);
        }
    }

    private void advanceRepeat(Actions actions) {
        if (awaitingRepeat == actions.repeatMode) {
            return;
        }
        if (awaitingRepeat == RepeatMode.OFF) {
            repeatAfterOff = actions.repeatMode;
        } else if (awaitingRepeat == RepeatMode.ONE && actions.repeatMode == RepeatMode.OFF
                && repeatAfterOff == RepeatMode.ONE && repeatTarget == RepeatMode.ALL) {
            // A two-mode queue has already returned to Off.
            repeatTarget = RepeatMode.OFF;
        }
        awaitingRepeat = null;

        if (actions.repeatMode == repeatTarget) {
            clearRepeat();
            return;
        }
        if (!attemptedRepeatModes.add(actions.repeatMode)) {
            if (repeatTarget == RepeatMode.OFF) {
                clearRepeat();
                return;
            }
            // Keep cycling from the reported mode to Off when a requested mode is absent.
            repeatTarget = RepeatMode.OFF;
            attemptedRepeatModes.clear();
            advanceRepeat(actions);
            return;
        }
        awaitingRepeat = actions.repeatMode;
        main.removeCallbacks(repeatTimeout);
        main.postDelayed(repeatTimeout, REPEAT_ACK_MS);
        send(actions.repeat);
    }

    private void updateShuffle(Actions actions) {
        if (actions.shuffle == null) {
            clearShuffle();
        } else if (sentShuffleTarget != null && actions.shuffled == sentShuffleTarget) {
            sentShuffleTarget = null;
            main.removeCallbacks(shuffleTimeout);
        }
        if (shuffleTarget != null && sentShuffleTarget == null) {
            if (actions.shuffled == shuffleTarget) {
                clearShuffle();
            } else {
                sentShuffleTarget = shuffleTarget;
                main.postDelayed(shuffleTimeout, SHUFFLE_ACK_MS);
                send(actions.shuffle);
            }
        }
        renderShuffle(actions);
    }

    private boolean desiredShuffle(Actions actions) {
        return shuffleTarget == null ? actions.shuffled : shuffleTarget;
    }

    private void send(PlaybackState.CustomAction action) {
        session.getTransportControls().sendCustomAction(action, action.getExtras());
    }

    private void onRepeatTimeout() {
        repeatAfterOff = null;
        queuedRepeatTaps = 0;
        clearRepeat();
        renderRepeat(new Actions(session.getPlaybackState()));
    }

    private void onShuffleTimeout() {
        clearShuffle();
        renderShuffle(new Actions(session.getPlaybackState()));
    }

    private void renderRepeat(Actions actions) {
        RepeatMode mode = actions.repeatMode;
        boolean available = actions.repeat != null;
        if (mode == displayedRepeat && available == repeatAvailable) {
            return;
        }
        displayedRepeat = mode;
        repeatAvailable = available;
        repeatButton.setImageResource(mode.icon);
        render(repeatButton, mode != RepeatMode.OFF, available,
                available ? mode.label : "Repeat unavailable");
    }

    private void renderShuffle(Actions actions) {
        boolean shuffled = desiredShuffle(actions);
        boolean available = actions.shuffle != null;
        if (displayedShuffle != null && shuffled == displayedShuffle && available == shuffleAvailable) {
            return;
        }
        displayedShuffle = shuffled;
        shuffleAvailable = available;
        render(shuffleButton, shuffled, available,
                available ? (shuffled ? "Shuffle on" : "Shuffle off") : "Shuffle unavailable");
    }

    private void render(ImageButton button, boolean active, boolean available, String label) {
        button.setEnabled(available);
        button.setAlpha(available ? 1f : 0.4f);
        button.setImageTintList(ColorStateList.valueOf(active ? activeTint : mutedTint));
        button.setContentDescription(label);
    }
}
