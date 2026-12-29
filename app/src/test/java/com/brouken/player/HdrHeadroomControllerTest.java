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
        testHybridSmearSafeHdrCurve();
        testPerceptualCurveMonotonicAndBounded();
        testThermalTelemetryNeverCollapsesBrightnessCurve();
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

        float[] testNits = {2f, 20f, 40f, 70f, 100f, 175f, 463f, 800f, 1100f, 1400f};
        for (float n : testNits) {
            float b = c.nitsToBrightness(n);
            float roundTrip = c.brightnessToNits(b);
            assertNear("round-trip " + n + " nits", n, roundTrip, 0.05f);
        }
    }

    private static void testHybridSmearSafeHdrCurve() {
        HdrHeadroomController c = new HdrHeadroomController();
        // Default floor is 70 nits (above Pixel 8a's ~50-nit OLED smear zone)
        assertNear("default floor 70 nits", 70.0f, c.getReadabilityFloorNits(), 0.01f);
        // 1400 / 8 = 175 nits sweet-spot ceiling at step 20/30
        assertNear("default 8x sweet-spot ceiling", 175.0f, c.getEffectiveMaxSdrNits(), 0.05f);

        float bottomBrightness = c.stepToScreenBrightness(0, true);
        assertNear("step 0 maps to 70 nits floor", 70.0f, c.brightnessToNits(bottomBrightness), 0.1f);

        float sweetSpotBrightness = c.stepToScreenBrightness(HdrHeadroomController.HDR_SWEET_SPOT_STEP, true);
        assertNear("step 20 maps to 175 nits sweet spot", 175.0f, c.brightnessToNits(sweetSpotBrightness), 0.15f);

        float topBrightness = c.stepToScreenBrightness(HdrHeadroomController.MAX_STEPS, true);
        assertNear("step 30 maps to 1.0 full max brightness", 1.0f, topBrightness, 0.001f);
        assertNear("step 30 maps to 1400 nits", 1400.0f, c.brightnessToNits(topBrightness), 0.1f);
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
        // Step 10 (midpoint of 0..20 HDR zone): 70 + 0.5^2.2 * (175 - 70) ~= 92.85 nits
        float step10Nits = c.brightnessToNits(c.stepToScreenBrightness(10, true));
        assertTrue("step 10 perceptual HDR midpoint (" + step10Nits + ")", step10Nits > 85f && step10Nits < 100f);

        // Step 25 (midpoint of 20..30 boost zone): 175 + 0.5^2.2 * (1400 - 175) ~= 441.6 nits
        float step25Nits = c.brightnessToNits(c.stepToScreenBrightness(25, true));
        assertTrue("step 25 boost midpoint (" + step25Nits + ")", step25Nits > 400f && step25Nits < 500f);
    }

    private static void testThermalTelemetryNeverCollapsesBrightnessCurve() {
        HdrHeadroomController c = new HdrHeadroomController();
        float beforeStep20 = c.stepToScreenBrightness(20, true);
        float beforeStep30 = c.stepToScreenBrightness(30, true);

        // Simulate Pixel 8a warm state: live ratio drops to 1.7x at 175 nits
        float b175 = c.nitsToBrightness(175.0f);
        boolean accepted = c.onHdrSdrRatioChanged(1.7f, b175, 1000L);
        assertTrue("thermal sample accepted", accepted);
        assertTrue("thermalCapped flag set for telemetry", c.isThermalCapped());
        assertNear("inferred peak ~297.5 nits", 297.5f, c.getEstimatedPeakNits(), 1.0f);

        // Critical regression guard: sweet-spot ceiling & slider curve MUST NOT collapse!
        assertNear("sweet-spot ceiling unchanged at 175 nits", 175.0f, c.getEffectiveMaxSdrNits(), 0.05f);
        assertNear("step 20 unchanged under thermal cap", beforeStep20, c.stepToScreenBrightness(20, true), 0.0001f);
        assertNear("step 30 still reaches 1.0 under thermal cap", beforeStep30, c.stepToScreenBrightness(30, true), 0.0001f);

        // Recovery back to 8.0x clears thermal telemetry flag
        c.onHdrSdrRatioChanged(8.0f, c.nitsToBrightness(70.0f), 2000L);
        assertTrue("thermal cap cleared on recovery", !c.isThermalCapped());
        assertNear("inferred peak restored to 1400 nits", 1400.0f, c.getEstimatedPeakNits(), 0.1f);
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
