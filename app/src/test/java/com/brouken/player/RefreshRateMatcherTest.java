package com.brouken.player;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Standalone pure-Java unit test suite for {@link RefreshRateMatcher}.
 */
public class RefreshRateMatcherTest {

    private static int passed = 0;
    private static int failed = 0;

    private static final RefreshRateMatcher.ModeOption PIXEL_60 =
            new RefreshRateMatcher.ModeOption(1, 1080, 2400, 60.0f);
    private static final RefreshRateMatcher.ModeOption PIXEL_120 =
            new RefreshRateMatcher.ModeOption(2, 1080, 2400, 120.00001f);
    private static final List<RefreshRateMatcher.ModeOption> PIXEL_8A_MODES =
            Arrays.asList(PIXEL_60, PIXEL_120);

    public static void main(String[] args) {
        testPixel8aCinemaAndNtsc24();
        testPixel8a30And60DropTo60Hz();
        testPixel8aNonIntegerFallbackTo120Hz();
        testPixel8a120FpsStaysAt120Hz();
        testInvalidAndEdgeFrameRates();
        testMixedResolutionFiltering();
        testMultiTierTvPanel();

        System.out.println("RefreshRateMatcherTest: " + passed + " passed, " + failed + " failed.");
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void testPixel8aCinemaAndNtsc24() {
        // 23.976 fps -> 120 Hz (mode 2), never 60 Hz
        assertEquals("23.976 fps picks 120 Hz", 2,
                RefreshRateMatcher.selectBestMode(24000f / 1001f, PIXEL_60, PIXEL_8A_MODES).modeId);
        // 24.0 fps -> 120 Hz (mode 2)
        assertEquals("24.0 fps picks 120 Hz", 2,
                RefreshRateMatcher.selectBestMode(24.0f, PIXEL_60, PIXEL_8A_MODES).modeId);
        // 24 fps must NOT match 60 Hz
        assertTrue("24 fps rejects 60 Hz", !RefreshRateMatcher.isCadenceMatch(60.0f, 24.0f));
        assertTrue("23.976 fps rejects 60 Hz", !RefreshRateMatcher.isCadenceMatch(60.0f, 24000f / 1001f));
    }

    private static void testPixel8a30And60DropTo60Hz() {
        // Starting from 120 Hz, 29.97 / 30 / 59.94 / 60 fps all pick 60 Hz (mode 1)
        assertEquals("29.97 fps picks 60 Hz", 1,
                RefreshRateMatcher.selectBestMode(30000f / 1001f, PIXEL_120, PIXEL_8A_MODES).modeId);
        assertEquals("30.0 fps picks 60 Hz", 1,
                RefreshRateMatcher.selectBestMode(30.0f, PIXEL_120, PIXEL_8A_MODES).modeId);
        assertEquals("59.94 fps picks 60 Hz", 1,
                RefreshRateMatcher.selectBestMode(60000f / 1001f, PIXEL_120, PIXEL_8A_MODES).modeId);
        assertEquals("60.0 fps picks 60 Hz", 1,
                RefreshRateMatcher.selectBestMode(60.0f, PIXEL_120, PIXEL_8A_MODES).modeId);
        // 15 fps is exact 4x of 60 Hz
        assertEquals("15.0 fps picks 60 Hz", 1,
                RefreshRateMatcher.selectBestMode(15.0f, PIXEL_120, PIXEL_8A_MODES).modeId);
    }

    private static void testPixel8aNonIntegerFallbackTo120Hz() {
        // 25 / 48 / 50 / 90 fps have no integer multiple on 60/120 -> fallback to 120 Hz (lowest judder step)
        assertEquals("25 fps falls back to 120 Hz", 2,
                RefreshRateMatcher.selectBestMode(25.0f, PIXEL_60, PIXEL_8A_MODES).modeId);
        assertEquals("48 fps falls back to 120 Hz", 2,
                RefreshRateMatcher.selectBestMode(48.0f, PIXEL_60, PIXEL_8A_MODES).modeId);
        assertEquals("50 fps falls back to 120 Hz", 2,
                RefreshRateMatcher.selectBestMode(50.0f, PIXEL_60, PIXEL_8A_MODES).modeId);
        assertEquals("90 fps falls back to 120 Hz", 2,
                RefreshRateMatcher.selectBestMode(90.0f, PIXEL_60, PIXEL_8A_MODES).modeId);
        // 40 fps IS an exact 3x multiple of 120 Hz
        assertEquals("40 fps matches 120 Hz", 2,
                RefreshRateMatcher.selectBestMode(40.0f, PIXEL_60, PIXEL_8A_MODES).modeId);
    }

    private static void testPixel8a120FpsStaysAt120Hz() {
        assertEquals("120 fps picks 120 Hz", 2,
                RefreshRateMatcher.selectBestMode(120.0f, PIXEL_60, PIXEL_8A_MODES).modeId);
    }

    private static void testInvalidAndEdgeFrameRates() {
        assertEquals("NO_VALUE (-1) keeps active mode", 1,
                RefreshRateMatcher.selectBestMode(-1.0f, PIXEL_60, PIXEL_8A_MODES).modeId);
        assertEquals("0 fps keeps active mode", 2,
                RefreshRateMatcher.selectBestMode(0.0f, PIXEL_120, PIXEL_8A_MODES).modeId);
        assertEquals("NaN keeps active mode", 1,
                RefreshRateMatcher.selectBestMode(Float.NaN, PIXEL_60, PIXEL_8A_MODES).modeId);
        assertEquals("Infinity keeps active mode", 2,
                RefreshRateMatcher.selectBestMode(Float.POSITIVE_INFINITY, PIXEL_120, PIXEL_8A_MODES).modeId);
        assertEquals("Single-mode panel keeps active mode", 1,
                RefreshRateMatcher.selectBestMode(24.0f, PIXEL_60, Collections.singletonList(PIXEL_60)).modeId);
    }

    private static void testMixedResolutionFiltering() {
        RefreshRateMatcher.ModeOption otherRes120 =
                new RefreshRateMatcher.ModeOption(9, 1440, 3200, 120.0f);
        List<RefreshRateMatcher.ModeOption> modes = Arrays.asList(PIXEL_60, otherRes120);
        // Must not switch to a different physical resolution
        assertEquals("ignores different resolution mode", 1,
                RefreshRateMatcher.selectBestMode(24.0f, PIXEL_60, modes).modeId);
    }

    private static void testMultiTierTvPanel() {
        RefreshRateMatcher.ModeOption m23976 = new RefreshRateMatcher.ModeOption(10, 3840, 2160, 23.976f);
        RefreshRateMatcher.ModeOption m24 = new RefreshRateMatcher.ModeOption(11, 3840, 2160, 24.0f);
        RefreshRateMatcher.ModeOption m50 = new RefreshRateMatcher.ModeOption(12, 3840, 2160, 50.0f);
        RefreshRateMatcher.ModeOption m60 = new RefreshRateMatcher.ModeOption(13, 3840, 2160, 60.0f);
        List<RefreshRateMatcher.ModeOption> tvModes = Arrays.asList(m23976, m24, m50, m60);

        // Exact tie-break between 23.976 and 24.0 picks 23.976 for 23.976 content
        assertEquals("TV picks exact 23.976 mode", 10,
                RefreshRateMatcher.selectBestMode(24000f / 1001f, m60, tvModes).modeId);
        assertEquals("TV picks exact 24.0 mode", 11,
                RefreshRateMatcher.selectBestMode(24.0f, m60, tvModes).modeId);
        assertEquals("TV picks 50 Hz for 25 fps", 12,
                RefreshRateMatcher.selectBestMode(25.0f, m60, tvModes).modeId);
    }

    private static void assertTrue(String label, boolean cond) {
        if (cond) {
            passed++;
        } else {
            failed++;
            System.err.println("FAIL: " + label);
        }
    }

    private static void assertEquals(String label, int expected, int actual) {
        if (expected == actual) {
            passed++;
        } else {
            failed++;
            System.err.println("FAIL: " + label + " (expected " + expected + ", got " + actual + ")");
        }
    }
}
