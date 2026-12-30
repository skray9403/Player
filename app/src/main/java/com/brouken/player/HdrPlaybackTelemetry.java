package com.brouken.player;

import java.util.Locale;

/**
 * Pure-Java helper for HDR v3 playback enhancements:
 * - HDR-safe subtitle dimming color calculation
 * - Controlled Dialogue Boost / Night Mode loudness gain calculation
 * - In-app HDR & Decoder Health HUD formatting and throttled state tracking
 * - Brightness HUD sweet-spot indicator formatting
 */
public class HdrPlaybackTelemetry {

    public static final int HDR_SUBTITLE_FOREGROUND_RGB = 0x00B8B8B8;
    public static final int DIALOGUE_BOOST_GAIN_MB = 450;
    public static final int VOLUME_BOOST_STEP_MB = 200;
    public static final int MAX_LOUDNESS_GAIN_MB = 2000;
    public static final long HUD_UPDATE_THROTTLE_MS = 500L;

    public static final String FORMAT_SDR = "SDR";
    public static final String FORMAT_HDR10 = "HDR10";
    public static final String FORMAT_HDR10_NO_STATIC = "HDR10 (no static)";
    public static final String FORMAT_DV_HDR10 = "DV\u2192HDR10";
    public static final String FORMAT_HLG = "HLG";

    private volatile String hdrFormat = FORMAT_SDR;
    private volatile String decoderName = "";
    private volatile boolean hardwareDecoder = true;
    private volatile boolean usingDvFallback = false;
    private int decoderInitCount = 0;
    private int decoderResetCount = 0;
    private long videoBitrateBps = 0L;
    private long droppedFrames = 0L;
    private volatile float liveHdrSdrRatio = 1.0f;
    private volatile float activeRefreshRateHz = 60.0f;
    private long lastHudUpdateMs = Long.MIN_VALUE;

    public static int resolveSubtitleForegroundColor(int baseColor, boolean hdrActive, boolean dimmingEnabled) {
        if (!hdrActive || !dimmingEnabled) {
            return baseColor;
        }
        int alpha = baseColor & 0xFF000000;
        if (alpha == 0) {
            return baseColor;
        }
        return alpha | HDR_SUBTITLE_FOREGROUND_RGB;
    }

    public static int computeEffectiveLoudnessGainMb(int boostLevel, boolean dialogueBoostEnabled) {
        int clampedBoost = Math.max(0, boostLevel);
        int gain = clampedBoost * VOLUME_BOOST_STEP_MB + (dialogueBoostEnabled ? DIALOGUE_BOOST_GAIN_MB : 0);
        return Math.min(MAX_LOUDNESS_GAIN_MB, gain);
    }

    public static boolean shouldEnableLoudnessEnhancer(int boostLevel, boolean dialogueBoostEnabled) {
        return computeEffectiveLoudnessGainMb(boostLevel, dialogueBoostEnabled) > 0;
    }

    public static String classifyHdrFormat(
            boolean isDolbyVision,
            boolean isTransferHdr,
            boolean isHlg,
            boolean hasHdrStaticInfo,
            boolean usingHevcFallback
    ) {
        if (!isTransferHdr && !isDolbyVision) {
            return FORMAT_SDR;
        }
        if (isDolbyVision) {
            return usingHevcFallback ? FORMAT_DV_HDR10 : "DV";
        }
        if (isHlg) {
            return FORMAT_HLG;
        }
        return hasHdrStaticInfo ? FORMAT_HDR10 : FORMAT_HDR10_NO_STATIC;
    }

    public static boolean isHardwareDecoderName(String name) {
        if (name == null || name.isEmpty()) {
            return true;
        }
        return !name.startsWith("c2.android.") && !name.startsWith("OMX.google.");
    }

    public static String formatBrightnessHud(
            int level,
            boolean hdrVideoActive,
            boolean displayHdrRatioAvailable,
            boolean hdrHeadroomLockActive,
            float liveRatio,
            float activeHz,
            boolean hwDecoder
    ) {
        if (!(hdrVideoActive && displayHdrRatioAvailable && liveRatio > 1.0f)) {
            return " " + level;
        }
        String marker = "";
        if (hdrHeadroomLockActive) {
            if (level == HdrHeadroomController.HDR_SWEET_SPOT_STEP) {
                marker = " \u00B7 HDR Peak";
            } else if (level > HdrHeadroomController.HDR_SWEET_SPOT_STEP) {
                marker = " \u00B7 Boost";
            }
        }
        return " " + level
                + marker
                + " \u00B7 " + String.format(Locale.US, "%.1fx", liveRatio)
                + " \u00B7 " + Math.round(activeHz) + "Hz "
                + (hwDecoder ? "HW" : "SW");
    }

    public synchronized void resetForNewMedia() {
        hdrFormat = FORMAT_SDR;
        decoderName = "";
        hardwareDecoder = true;
        usingDvFallback = false;
        decoderInitCount = 0;
        decoderResetCount = 0;
        videoBitrateBps = 0L;
        droppedFrames = 0L;
        liveHdrSdrRatio = 1.0f;
        lastHudUpdateMs = Long.MIN_VALUE;
    }

    public void setUsingDvFallback(boolean usingDvFallback) {
        this.usingDvFallback = usingDvFallback;
    }

    public synchronized void recordDecoderInitialized(String name) {
        this.decoderName = name != null ? name : "";
        this.hardwareDecoder = isHardwareDecoderName(this.decoderName);
        this.decoderInitCount++;
        if (this.decoderInitCount > 1) {
            this.decoderResetCount++;
        }
    }

    public synchronized void recordInputFormat(
            boolean isDolbyVision,
            boolean isTransferHdr,
            boolean isHlg,
            boolean hasHdrStaticInfo,
            int bitrateBps,
            boolean isDecoderReuseNo
    ) {
        this.hdrFormat = classifyHdrFormat(isDolbyVision, isTransferHdr, isHlg, hasHdrStaticInfo, usingDvFallback);
        if (bitrateBps > 0) {
            this.videoBitrateBps = bitrateBps;
        }
    }

    public synchronized void recordBandwidthEstimate(long bitrateEstimateBps) {
        if (this.videoBitrateBps <= 0L && bitrateEstimateBps > 0L) {
            this.videoBitrateBps = bitrateEstimateBps;
        }
    }

    public synchronized void recordDroppedFrames(int count) {
        if (count > 0) {
            this.droppedFrames += count;
        }
    }

    public void recordHdrSdrRatio(float ratio) {
        if (Float.isFinite(ratio) && ratio >= 1.0f) {
            this.liveHdrSdrRatio = ratio;
        }
    }

    public void resetHdrSdrRatio() {
        this.liveHdrSdrRatio = 1.0f;
    }

    public void recordRefreshRateHz(float hz) {
        if (Float.isFinite(hz) && hz > 0f) {
            this.activeRefreshRateHz = hz;
        }
    }

    public synchronized boolean shouldUpdateHud(long nowMs, boolean force) {
        if (force || lastHudUpdateMs == Long.MIN_VALUE || (nowMs - lastHudUpdateMs) >= HUD_UPDATE_THROTTLE_MS) {
            lastHudUpdateMs = nowMs;
            return true;
        }
        return false;
    }

    public String getHdrFormat() {
        return hdrFormat;
    }

    public synchronized int getDecoderResetCount() {
        return decoderResetCount;
    }

    public synchronized long getDroppedFrames() {
        return droppedFrames;
    }

    public boolean isHardwareDecoder() {
        return hardwareDecoder;
    }

    public synchronized String formatHudLine() {
        StringBuilder sb = new StringBuilder();
        sb.append(hdrFormat);
        sb.append(" \u00B7 ").append(Math.round(activeRefreshRateHz)).append("Hz");
        if (liveHdrSdrRatio > 1.0f) {
            sb.append(" \u00B7 ").append(String.format(Locale.US, "%.1fx", liveHdrSdrRatio));
        }
        if (videoBitrateBps > 0L) {
            double mbps = videoBitrateBps / 1_000_000.0;
            sb.append(" \u00B7 ").append(String.format(Locale.US, "%.1f Mbps", mbps));
        }
        sb.append(" \u00B7 ").append(hardwareDecoder ? "HW" : "SW");
        if (droppedFrames > 0L) {
            sb.append(" \u00B7 drop ").append(droppedFrames);
        }
        if (decoderResetCount > 0) {
            sb.append(" \u00B7 \u26A0 RESET\u00D7").append(decoderResetCount);
        }
        return sb.toString();
    }
}
