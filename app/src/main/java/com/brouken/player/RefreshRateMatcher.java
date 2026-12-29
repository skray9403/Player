package com.brouken.player;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java display refresh-rate selector for video playback.
 *
 * Selects the lowest display mode (matching current physical resolution) whose refresh rate is
 * an integer multiple of the video frame rate within a 0.2% relative cadence tolerance (covering
 * exact rates and NTSC 1000/1001 rates like 23.976, 29.97, and 59.94 fps). When no mode is an
 * integer multiple (e.g. 25/48/50 fps on a 60/120 Hz panel), falls back to the highest refresh
 * rate at the current resolution to minimize frame-hold judder step.
 */
public final class RefreshRateMatcher {

    /**
     * Relative cadence tolerance (0.2%): accepts NTSC 1000/1001 drift (~0.1001%) while
     * rejecting false matches such as 24 fps @ 60 Hz (25%) or 25 fps @ 120 Hz (4%).
     */
    public static final double RELATIVE_TOLERANCE = 0.002;

    private RefreshRateMatcher() {
    }

    public static final class ModeOption {
        public final int modeId;
        public final int physicalWidth;
        public final int physicalHeight;
        public final float refreshRate;

        public ModeOption(int modeId, int physicalWidth, int physicalHeight, float refreshRate) {
            this.modeId = modeId;
            this.physicalWidth = physicalWidth;
            this.physicalHeight = physicalHeight;
            this.refreshRate = refreshRate;
        }
    }

    /**
     * Returns true if {@code refreshRate} is an integer multiple of {@code videoFps}
     * within {@link #RELATIVE_TOLERANCE}.
     */
    public static boolean isCadenceMatch(float refreshRate, float videoFps) {
        if (!Float.isFinite(refreshRate) || !Float.isFinite(videoFps) || refreshRate <= 0f || videoFps <= 0f) {
            return false;
        }
        if (refreshRate < videoFps * (1.0 - RELATIVE_TOLERANCE)) {
            return false;
        }
        double ratio = (double) refreshRate / (double) videoFps;
        long k = Math.max(1L, Math.round(ratio));
        double relErr = Math.abs(ratio - (double) k) / (double) k;
        return relErr <= RELATIVE_TOLERANCE;
    }

    /**
     * Computes relative cadence error {@code |modeHz / fps - k| / k} for the nearest integer k >= 1.
     */
    public static double relativeCadenceError(float refreshRate, float videoFps) {
        if (!Float.isFinite(refreshRate) || !Float.isFinite(videoFps) || refreshRate <= 0f || videoFps <= 0f) {
            return Double.POSITIVE_INFINITY;
        }
        double ratio = (double) refreshRate / (double) videoFps;
        long k = Math.max(1L, Math.round(ratio));
        return Math.abs(ratio - (double) k) / (double) k;
    }

    /**
     * Picks the optimal display mode from {@code supportedModes} matching {@code activeMode}'s
     * physical resolution. Never returns null when {@code activeMode} is non-null.
     */
    public static ModeOption selectBestMode(
            float videoFps,
            ModeOption activeMode,
            List<ModeOption> supportedModes
    ) {
        if (activeMode == null) {
            return null;
        }
        if (!Float.isFinite(videoFps) || videoFps <= 0f || supportedModes == null || supportedModes.isEmpty()) {
            return activeMode;
        }

        List<ModeOption> sameResModes = new ArrayList<>();
        ModeOption modeTop = activeMode;

        for (ModeOption mode : supportedModes) {
            if (mode == null || !Float.isFinite(mode.refreshRate) || mode.refreshRate <= 0f) {
                continue;
            }
            if (mode.physicalWidth == activeMode.physicalWidth
                    && mode.physicalHeight == activeMode.physicalHeight) {
                sameResModes.add(mode);
                if (mode.refreshRate > modeTop.refreshRate) {
                    modeTop = mode;
                }
            }
        }

        if (sameResModes.size() <= 1) {
            return activeMode;
        }

        ModeOption bestMatch = null;
        double bestErr = Double.POSITIVE_INFINITY;

        for (ModeOption mode : sameResModes) {
            if (isCadenceMatch(mode.refreshRate, videoFps)) {
                double err = relativeCadenceError(mode.refreshRate, videoFps);
                if (bestMatch == null
                        || mode.refreshRate < bestMatch.refreshRate - 0.05f
                        || (Math.abs(mode.refreshRate - bestMatch.refreshRate) <= 0.05f && err < bestErr)) {
                    bestMatch = mode;
                    bestErr = err;
                }
            }
        }

        return bestMatch != null ? bestMatch : modeTop;
    }
}
