package com.brouken.player;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.os.Build;
import android.view.Window;
import android.view.WindowManager;

import androidx.annotation.RequiresApi;

import java.util.Locale;

class BrightnessControl {

    private final Activity activity;
    private final HdrHeadroomController headroomController = new HdrHeadroomController();

    public int currentBrightnessLevel = -1;

    private boolean hdrHeadroomLockEnabled = true;
    private boolean hdrVideoActive = false;
    private boolean displayHdrRatioAvailable = false;
    private float liveHdrSdrRatio = 1.0f;
    private float activeRefreshRateHz = 60.0f;
    private boolean hardwareDecoder = true;

    public BrightnessControl(Activity activity) {
        this.activity = activity;
    }

    public void configureFromPrefs(final Prefs prefs) {
        if (prefs == null) {
            return;
        }
        this.hdrHeadroomLockEnabled = prefs.hdrHeadroomLock;
        this.headroomController.setReadabilityFloorNits(prefs.hdrReadabilityFloor);
    }

    public void setDisplayHdrRatioAvailable(final boolean available) {
        this.displayHdrRatioAvailable = available;
    }

    public void setHdrVideo(final boolean isHdrVideo) {
        if (this.hdrVideoActive != isHdrVideo) {
            this.hdrVideoActive = isHdrVideo;
            if (!isHdrVideo) {
                this.liveHdrSdrRatio = 1.0f;
            }
            applyWindowHdrMode(isHdrVideo);
            applyCurrentLevelSilently();
        }
    }

    public void setHardwareDecoder(final boolean hardwareDecoder) {
        this.hardwareDecoder = hardwareDecoder;
    }

    public void setActiveRefreshRateHz(final float refreshRateHz) {
        if (Float.isFinite(refreshRateHz) && refreshRateHz > 0f) {
            this.activeRefreshRateHz = refreshRateHz;
        }
    }

    public boolean isHdrVideoActive() {
        return hdrVideoActive;
    }

    public boolean isHdrHeadroomLockActive() {
        return hdrHeadroomLockEnabled && hdrVideoActive && displayHdrRatioAvailable;
    }

    public void onLiveHdrSdrRatio(final float ratio, final float refreshRateHz, final long nowMs) {
        setActiveRefreshRateHz(refreshRateHz);
        if (!Float.isFinite(ratio) || ratio < 1.0f) {
            return;
        }
        this.liveHdrSdrRatio = ratio;

        if (!isHdrHeadroomLockActive() || currentBrightnessLevel < 0) {
            return;
        }
        final float currentBrightness = getScreenBrightness();
        if (currentBrightness < 0f) {
            return;
        }
        // Update telemetry & thermal-cap tracking only; never re-apply or crush screenBrightness.
        headroomController.onHdrSdrRatioChanged(ratio, currentBrightness, nowMs);
    }

    public void applyCurrentLevelSilently() {
        if (currentBrightnessLevel >= 0) {
            setScreenBrightness(levelToBrightness(currentBrightnessLevel));
        }
    }

    public float getScreenBrightness() {
        Window window = activity.getWindow();
        if (window == null) {
            return WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        }
        return window.getAttributes().screenBrightness;
    }

    public void setScreenBrightness(final float brightness) {
        Window window = activity.getWindow();
        if (window == null) {
            return;
        }
        WindowManager.LayoutParams lp = window.getAttributes();
        lp.screenBrightness = brightness;
        window.setAttributes(lp);
    }

    private void applyWindowHdrMode(final boolean isHdrVideo) {
        Window window = activity.getWindow();
        if (window == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 26) {
            Api26HdrWindowHelper.setColorMode(window, isHdrVideo);
        }
        if (Build.VERSION.SDK_INT >= 35) {
            Api35HdrWindowHelper.setDesiredHdrHeadroom(window, isHdrVideo ? HdrHeadroomController.DEFAULT_TARGET_HDR_SDR_RATIO : 0f);
        }
    }

    public void changeBrightness(final CustomPlayerView playerView, final boolean increase, final boolean canSetAuto) {
        int newBrightnessLevel = (increase ? currentBrightnessLevel + 1 : currentBrightnessLevel - 1);

        if (canSetAuto && newBrightnessLevel < 0)
            currentBrightnessLevel = -1;
        else if (newBrightnessLevel >= 0 && newBrightnessLevel <= HdrHeadroomController.MAX_STEPS)
            currentBrightnessLevel = newBrightnessLevel;

        if (currentBrightnessLevel == -1 && canSetAuto)
            setScreenBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE);
        else if (currentBrightnessLevel != -1)
            setScreenBrightness(levelToBrightness(currentBrightnessLevel));

        playerView.setHighlight(false);

        if (currentBrightnessLevel == -1 && canSetAuto) {
            playerView.setIconBrightnessAuto();
            playerView.setCustomErrorMessage("");
        } else {
            playerView.setIconBrightness();
            playerView.setCustomErrorMessage(formatBrightnessHudMessage());
        }
    }

    private String formatBrightnessHudMessage() {
        return HdrPlaybackTelemetry.formatBrightnessHud(
                currentBrightnessLevel,
                hdrVideoActive,
                displayHdrRatioAvailable,
                isHdrHeadroomLockActive(),
                liveHdrSdrRatio,
                activeRefreshRateHz,
                hardwareDecoder
        );
    }

    float levelToBrightness(final int level) {
        return headroomController.stepToScreenBrightness(level, isHdrHeadroomLockActive());
    }

    @RequiresApi(26)
    private static final class Api26HdrWindowHelper {
        static void setColorMode(final Window window, final boolean isHdr) {
            window.setColorMode(isHdr ? ActivityInfo.COLOR_MODE_HDR : ActivityInfo.COLOR_MODE_DEFAULT);
        }
    }

    @RequiresApi(35)
    private static final class Api35HdrWindowHelper {
        static void setDesiredHdrHeadroom(final Window window, final float headroom) {
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.setDesiredHdrHeadroom(headroom);
            window.setAttributes(lp);
        }
    }
}
