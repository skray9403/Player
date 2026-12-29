package com.brouken.player;

/**
 * Pure-Java HDR headroom & perceptual brightness controller.
 *
 * Maps the player's brightness slider (0..1 or 0..30 steps) onto the display's
 * unclipped maximum HDR/SDR ratio window [readabilityFloorNits, max8xCeilingNits]
 * using a perceptual gamma curve (x^2.2), with debounced + hysteresis-filtered
 * live HDR/SDR ratio tracking to prevent feedback oscillation.
 */
public class HdrHeadroomController {

    public static final int MAX_STEPS = 30;
    public static final float DEFAULT_PANEL_MIN_NITS = 2.0f;
    public static final float DEFAULT_PANEL_NBM_MAX_NITS = 800.0f;
    public static final float DEFAULT_PANEL_NBM_TRANSITION = 0.57f;
    public static final float DEFAULT_PANEL_HBM_MAX_NITS = 1400.0f;
    public static final float DEFAULT_TARGET_HDR_SDR_RATIO = 8.0f;
    public static final float DEFAULT_READABILITY_FLOOR_NITS = 40.0f;
    public static final long DEFAULT_DEBOUNCE_MS = 400L;
    public static final float DEFAULT_HYSTERESIS_FRACTION = 0.05f;
    public static final double PERCEPTUAL_GAMMA = 2.2;

    public static final float FLOOR_DIM_NITS = 20.0f;
    public static final float FLOOR_ROOM_NITS = 40.0f;
    public static final float FLOOR_BRIGHT_NITS = 70.0f;

    private final float panelMinNits;
    private final float panelNbmMaxNits;
    private final float panelNbmTransition;
    private final float panelHbmMaxNits;
    private final float targetHdrSdrRatio;
    private final long debounceMs;
    private final float hysteresisFraction;

    private float readabilityFloorNits;
    private float estimatedPeakNits;
    private float lastAcceptedRatio = Float.NaN;
    private long lastUpdateMs = Long.MIN_VALUE;
    private boolean thermalCapped = false;

    public HdrHeadroomController() {
        this(
                DEFAULT_PANEL_MIN_NITS,
                DEFAULT_PANEL_NBM_MAX_NITS,
                DEFAULT_PANEL_NBM_TRANSITION,
                DEFAULT_PANEL_HBM_MAX_NITS,
                DEFAULT_TARGET_HDR_SDR_RATIO,
                DEFAULT_READABILITY_FLOOR_NITS,
                DEFAULT_DEBOUNCE_MS,
                DEFAULT_HYSTERESIS_FRACTION
        );
    }

    public HdrHeadroomController(
            float panelMinNits,
            float panelNbmMaxNits,
            float panelNbmTransition,
            float panelHbmMaxNits,
            float targetHdrSdrRatio,
            float readabilityFloorNits,
            long debounceMs,
            float hysteresisFraction
    ) {
        this.panelMinNits = Math.max(0.1f, panelMinNits);
        this.panelNbmMaxNits = Math.max(this.panelMinNits + 1.0f, panelNbmMaxNits);
        this.panelNbmTransition = clamp(panelNbmTransition, 0.05f, 0.95f);
        this.panelHbmMaxNits = Math.max(this.panelNbmMaxNits, panelHbmMaxNits);
        this.targetHdrSdrRatio = Math.max(1.0f, targetHdrSdrRatio);
        this.readabilityFloorNits = clamp(readabilityFloorNits, this.panelMinNits, this.panelHbmMaxNits);
        this.debounceMs = Math.max(0L, debounceMs);
        this.hysteresisFraction = clamp(hysteresisFraction, 0.0f, 0.5f);
        this.estimatedPeakNits = this.panelHbmMaxNits;
    }

    public void setReadabilityFloorNits(float floorNits) {
        this.readabilityFloorNits = clamp(floorNits, panelMinNits, panelHbmMaxNits);
    }

    public float getReadabilityFloorNits() {
        return readabilityFloorNits;
    }

    public float getEstimatedPeakNits() {
        return estimatedPeakNits;
    }

    public float getLastAcceptedRatio() {
        return Float.isNaN(lastAcceptedRatio) ? targetHdrSdrRatio : lastAcceptedRatio;
    }

    public boolean isThermalCapped() {
        return thermalCapped;
    }

    /**
     * Effective upper SDR brightness ceiling (in nits) that preserves the target HDR/SDR ratio,
     * never dropping below {@link #readabilityFloorNits}.
     */
    public float getEffectiveMaxSdrNits() {
        float unclippedCeiling = estimatedPeakNits / targetHdrSdrRatio;
        return Math.max(readabilityFloorNits, Math.min(unclippedCeiling, panelHbmMaxNits));
    }

    /**
     * Feeds a live {@code Display.getHdrSdrRatio()} callback into the controller.
     *
     * @param liveRatio               Live HDR/SDR ratio reported by Android Display API.
     * @param currentScreenBrightness Current linear window brightness in [0.0, 1.0].
     * @param nowMs                   Monotonic timestamp in milliseconds.
     * @return true if the sample was accepted and updated internal headroom state; false if filtered.
     */
    public boolean onHdrSdrRatioChanged(float liveRatio, float currentScreenBrightness, long nowMs) {
        if (Float.isNaN(liveRatio) || Float.isInfinite(liveRatio) || liveRatio < 1.0f) {
            return false;
        }
        if (Float.isNaN(currentScreenBrightness) || Float.isInfinite(currentScreenBrightness)) {
            return false;
        }

        boolean isFirstSample = Float.isNaN(lastAcceptedRatio);
        if (!isFirstSample) {
            if (nowMs - lastUpdateMs < debounceMs) {
                return false;
            }
            float relativeDelta = Math.abs(liveRatio - lastAcceptedRatio) / Math.max(1.0f, lastAcceptedRatio);
            if (relativeDelta < hysteresisFraction) {
                return false;
            }
        }

        lastAcceptedRatio = liveRatio;
        lastUpdateMs = nowMs;

        float sdrNits = brightnessToNits(clamp(currentScreenBrightness, 0.0f, 1.0f));

        // On Pixel 8a, Android's sdrToHdrRatioSpline ramps 4.0x -> 8.0x between 2 and 5 nits.
        // Only infer a thermal/power ceiling when SDR is >= 5 nits and live ratio is below target.
        if (sdrNits >= 5.0f && liveRatio < targetHdrSdrRatio * 0.98f) {
            float inferredPeak = clamp(sdrNits * liveRatio, panelMinNits, panelHbmMaxNits);
            estimatedPeakNits = inferredPeak;
            thermalCapped = inferredPeak < panelHbmMaxNits * 0.95f;
        } else if (liveRatio >= targetHdrSdrRatio * 0.98f) {
            // Unclipped headroom restored: recover toward full HBM peak.
            estimatedPeakNits = panelHbmMaxNits;
            thermalCapped = false;
        }

        return true;
    }

    /**
     * Maps a normalized slider position [0.0, 1.0] to Android window screenBrightness [0.0, 1.0].
     */
    public float sliderFractionToScreenBrightness(float sliderFraction, boolean hdrHeadroomLockEnabled) {
        float clamped = clamp(sliderFraction, 0.0f, 1.0f);
        if (!hdrHeadroomLockEnabled) {
            // Match Just Player's legacy quadratic curve when HDR headroom lock is disabled.
            double d = 0.064 + 0.936 * clamped;
            return clamp((float) (d * d), 0.0f, 1.0f);
        }

        double perceptual = Math.pow(clamped, PERCEPTUAL_GAMMA);
        float maxSdr = getEffectiveMaxSdrNits();
        float targetNits = (float) (readabilityFloorNits + perceptual * (maxSdr - readabilityFloorNits));
        return clamp(nitsToBrightness(targetNits), 0.0f, 1.0f);
    }

    /**
     * Maps Just Player's discrete brightness step [0..30] to Android window screenBrightness [0.0, 1.0].
     */
    public float stepToScreenBrightness(int level, boolean hdrHeadroomLockEnabled) {
        int clampedLevel = Math.max(0, Math.min(MAX_STEPS, level));
        return sliderFractionToScreenBrightness(clampedLevel / (float) MAX_STEPS, hdrHeadroomLockEnabled);
    }

    /**
     * Piecewise-linear panel spline: linear backlight [0.0, 1.0] -> luminance in nits.
     */
    public float brightnessToNits(float brightness) {
        float b = clamp(brightness, 0.0f, 1.0f);
        if (b <= panelNbmTransition) {
            float t = b / panelNbmTransition;
            return panelMinNits + t * (panelNbmMaxNits - panelMinNits);
        } else {
            float t = (b - panelNbmTransition) / (1.0f - panelNbmTransition);
            return panelNbmMaxNits + t * (panelHbmMaxNits - panelNbmMaxNits);
        }
    }

    /**
     * Inverse piecewise-linear panel spline: luminance in nits -> linear backlight [0.0, 1.0].
     */
    public float nitsToBrightness(float nits) {
        float n = clamp(nits, panelMinNits, panelHbmMaxNits);
        if (n <= panelNbmMaxNits) {
            float t = (n - panelMinNits) / (panelNbmMaxNits - panelMinNits);
            return clamp(t * panelNbmTransition, 0.0f, 1.0f);
        } else {
            float t = (n - panelNbmMaxNits) / (panelHbmMaxNits - panelNbmMaxNits);
            return clamp(panelNbmTransition + t * (1.0f - panelNbmTransition), 0.0f, 1.0f);
        }
    }

    /**
     * Formats a compact transient HUD pill label while adjusting brightness.
     * Example: "8.0x · 120 Hz · HW"
     */
    public static String formatHudStatus(float liveRatio, float activeHz, boolean hardwareDecoder, boolean hdrLockEnabled) {
        String ratioStr = liveRatio >= 1.0f ? String.format(java.util.Locale.US, "%.1fx", liveRatio) : "SDR";
        int hzRounded = Math.round(activeHz);
        String decStr = hardwareDecoder ? "HW" : "SW";
        String lockTag = hdrLockEnabled ? " LOCK" : "";
        return ratioStr + lockTag + " \u00B7 " + hzRounded + " Hz \u00B7 " + decStr;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
