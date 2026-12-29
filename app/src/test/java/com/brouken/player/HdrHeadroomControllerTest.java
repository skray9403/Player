package com.brouken.player;

/**
 * Standalone unit test suite for {@link HdrHeadroomController}.
 * Runnable directly via `javac` + `java` without Android SDK or JUnit runtime.
 */
public class HdrHeadroomControllerTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        testSplineRoundTrip();
        testUnclippedEightXCeiling();
        testPerceptualCurveMonotonicAndBounded();
        testThermalCapShrinksCeilingButRespectsFloor();
        testDebounceAndHysteresisPreventOscillation();
        testLegacyFallbackWhenLockDisabled();
        testHudFormatting();

        System.out.println("HdrHeadroomControllerTest: " + passed + " passed, " + failed + " failed.");
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void testSplineRoundTrip() {
        HdrHeadroomController c = new HdrHeadroomController();
        assertNear("min nits", 2.0f, c.brightnessToNits(0.0f), 0.01f);
        assertNear("nbm transition nits", 800.0f, c.brightnessToNits(0.57f), 0.01f);
        assertNear("hbm max nits", 1400.0f, c.brightnessToNits(1.0f), 0.01f);

        float[] testNits = {2f, 20f, 40f, 100f, 175f, 463f, 800f, 1100f, 1400f};
        for (float n : testNits) {
            float b = c.nitsToBrightness(n);
            float roundTrip = c.brightnessToNits(b);
            assertNear("round-trip " + n + " nits", n, roundTrip, 0.05f);
        }
    }

    private static void testUnclippedEightXCeiling() {
        HdrHeadroomController c = new HdrHeadroomController();
        // 1400 / 8 = 175 nits SDR ceiling
        assertNear("default 8x ceiling", 175.0f, c.getEffectiveMaxSdrNits(), 0.05f);

        float topBrightness = c.stepToScreenBrightness(HdrHeadroomController.MAX_STEPS, true);
        assertNear("top step maps to 175 nits", 175.0f, c.brightnessToNits(topBrightness), 0.1f);

        float bottomBrightness = c.stepToScreenBrightness(0, true);
        assertNear("bottom step maps to 40 nits floor", 40.0f, c.brightnessToNits(bottomBrightness), 0.1f);
    }

    private static void testPerceptualCurveMonotonicAndBounded() {
        HdrHeadroomController c = new HdrHeadroomController();
        float prev = -1.0f;
        for (int step = 0; step <= HdrHeadroomController.MAX_STEPS; step++) {
            float b = c.stepToScreenBrightness(step, true);
            assertTrue("in bounds [0,1] step " + step, b >= 0.0f && b <= 1.0f);
            assertTrue("strictly increasing at step " + step, b > prev);
            prev = b;
        }
        // Verify x^2.2 concavity: midpoint step 15 should be well below linear midpoint (107.5 nits)
        float midNits = c.brightnessToNits(c.stepToScreenBrightness(15, true));
        assertTrue("perceptual midpoint < linear midpoint (" + midNits + ")", midNits > 60f && midNits < 75f);
    }

    private static void testThermalCapShrinksCeilingButRespectsFloor() {
        HdrHeadroomController c = new HdrHeadroomController();
        // Simulate Pixel 8a warm state: SDR at ~115 nits, live ratio drops to 4.0x => ~460 nits peak
        float b115 = c.nitsToBrightness(115.75f);
        boolean accepted = c.onHdrSdrRatioChanged(4.0f, b115, 1000L);
        assertTrue("thermal sample accepted", accepted);
        assertTrue("thermalCapped flag set", c.isThermalCapped());
        assertNear("inferred peak ~463 nits", 463.0f, c.getEstimatedPeakNits(), 0.5f);
        // 463 / 8 = 57.875 nits (> 40 nit floor)
        assertNear("ceiling shrinks to ~57.875 nits", 57.875f, c.getEffectiveMaxSdrNits(), 0.2f);

        // Extreme thermal cap: peak ~200 nits => 200 / 8 = 25 nits, must clamp to 40-nit readability floor
        float b100 = c.nitsToBrightness(100.0f);
        c.onHdrSdrRatioChanged(2.0f, b100, 2000L);
        assertNear("floor protects readability at 40 nits", 40.0f, c.getEffectiveMaxSdrNits(), 0.05f);

        // Recovery back to 8.0x restores full 175-nit ceiling
        c.onHdrSdrRatioChanged(8.0f, c.nitsToBrightness(40.0f), 3000L);
        assertTrue("thermal cap cleared on recovery", !c.isThermalCapped());
        assertNear("ceiling restored to 175 nits", 175.0f, c.getEffectiveMaxSdrNits(), 0.1f);
    }

    private static void testDebounceAndHysteresisPreventOscillation() {
        HdrHeadroomController c = new HdrHeadroomController();
        float b100 = c.nitsToBrightness(100.0f);

        assertTrue("first sample accepted", c.onHdrSdrRatioChanged(6.0f, b100, 1000L));
        // Within 400 ms debounce window -> rejected
        assertTrue("within debounce rejected", !c.onHdrSdrRatioChanged(3.0f, b100, 1200L));
        // After debounce, within 5% hysteresis (6.0 -> 6.2 is 3.3%) -> rejected
        assertTrue("within hysteresis rejected", !c.onHdrSdrRatioChanged(6.2f, b100, 1500L));
        // After debounce, outside 5% hysteresis (6.0 -> 5.0 is 16.7%) -> accepted
        assertTrue("outside hysteresis accepted", c.onHdrSdrRatioChanged(5.0f, b100, 1600L));
        // Invalid values rejected
        assertTrue("NaN rejected", !c.onHdrSdrRatioChanged(Float.NaN, b100, 3000L));
        assertTrue("ratio < 1 rejected", !c.onHdrSdrRatioChanged(0.5f, b100, 3000L));
    }

    private static void testLegacyFallbackWhenLockDisabled() {
        HdrHeadroomController c = new HdrHeadroomController();
        float bMax = c.stepToScreenBrightness(HdrHeadroomController.MAX_STEPS, false);
        assertNear("legacy max is 1.0", 1.0f, bMax, 0.001f);
        float bZero = c.stepToScreenBrightness(0, false);
        assertNear("legacy zero is 0.064^2", 0.064f * 0.064f, bZero, 0.0001f);
    }

    private static void testHudFormatting() {
        String s = HdrHeadroomController.formatHudStatus(8.0f, 120.00001f, true, true);
        assertTrue("hud string matches expected: " + s, "8.0x LOCK \u00B7 120 Hz \u00B7 HW".equals(s));
    }

    private static void assertTrue(String label, boolean cond) {
        if (cond) {
            passed++;
        } else {
            failed++;
            System.err.println("FAIL: " + label);
        }
    }

    private static void assertNear(String label, float expected, float actual, float tol) {
        if (Math.abs(expected - actual) <= tol) {
            passed++;
        } else {
            failed++;
            System.err.println("FAIL: " + label + " (expected " + expected + ", got " + actual + ")");
        }
    }
}
