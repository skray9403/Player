package com.brouken.player;

import android.app.Activity;
import android.view.WindowManager;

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
        if (headroomController.onHdrSdrRatioChanged(ratio, currentBrightness, nowMs)) {
            applyCurrentLevelSilently();
        }
    }

    public void applyCurrentLevelSilently() {
        if (currentBrightnessLevel >= 0) {
            setScreenBrightness(levelToBrightness(currentBrightnessLevel));
        }
    }

    public float getScreenBrightness() {
        return activity.getWindow().getAttributes().screenBrightness;
    }

    public void setScreenBrightness(final float brightness) {
        WindowManager.LayoutParams lp = activity.getWindow().getAttributes();
        lp.screenBrightness = brightness;
        activity.getWindow().setAttributes(lp);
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
        if (hdrVideoActive && displayHdrRatioAvailable && liveHdrSdrRatio > 1.0f) {
            return " " + currentBrightnessLevel
                    + " \u00B7 " + String.format(Locale.US, "%.1fx", liveHdrSdrRatio)
                    + " \u00B7 " + Math.round(activeRefreshRateHz) + "Hz "
                    + (hardwareDecoder ? "HW" : "SW");
        }
        return " " + currentBrightnessLevel;
    }

    float levelToBrightness(final int level) {
        return headroomController.stepToScreenBrightness(level, isHdrHeadroomLockActive());
    }
}
