package io.github.kelemiao.oleland.gta;

/**
 * Easing and shake curves for the GTA camera, ported from Oleda's {@code CineMath} (MIT).
 */
final class GtaMath {
    private GtaMath() {
    }

    static float clamp01(float v) {
        return v < 0.0F ? 0.0F : (v > 1.0F ? 1.0F : v);
    }

    static float smoothStep(float value) {
        float x = clamp01(value);
        return x * x * (3.0F - 2.0F * x);
    }

    private static float cubicBezier(float t, float control1, float control2) {
        float oneMinusT = 1.0F - t;
        return 3.0F * oneMinusT * oneMinusT * t * control1 + 3.0F * oneMinusT * t * t * control2 + t * t * t;
    }

    private static float cubicBezierDerivative(float t, float control1, float control2) {
        float oneMinusT = 1.0F - t;
        return 3.0F * oneMinusT * oneMinusT * control1 + 6.0F * oneMinusT * t * (control2 - control1)
                + 3.0F * t * t * (1.0F - control2);
    }

    static float easeInOut(float progress) {
        float x = clamp01(progress);
        float t = x;
        for (int i = 0; i < 5; ++i) {
            float currentX = cubicBezier(t, 0.42F, 0.58F);
            float derivative = cubicBezierDerivative(t, 0.42F, 0.58F);
            if (Math.abs(derivative) < 1.0E-4F) {
                break;
            }
            t = clamp01(t - (currentX - x) / derivative);
        }
        return cubicBezier(t, 0.0F, 1.0F);
    }

    static float pulseAfter(float tick, float startTick) {
        float age = tick - startTick;
        if (age < 0.0F || age > 7.0F) {
            return 0.0F;
        }
        float x = age / 7.0F;
        return (1.0F - x) * (1.0F - x);
    }

    static float easeOutCubic(float progress) {
        float x = clamp01(progress);
        float inverse = 1.0F - x;
        return 1.0F - inverse * inverse * inverse;
    }

    static float bodyLookProgress(float progress) {
        return easeOutCubic(clamp01(progress * 1.5F));
    }

    static float lerpFloat(float from, float to, float progress) {
        float x = clamp01(progress);
        return from + (to - from) * x;
    }

    static float lerpDegrees(float from, float to, float progress) {
        return from + wrapDegrees(to - from) * clamp01(progress);
    }

    static float wrapDegrees(float value) {
        float wrapped = value % 360.0F;
        if (wrapped >= 180.0F) {
            wrapped -= 360.0F;
        }
        if (wrapped < -180.0F) {
            wrapped += 360.0F;
        }
        return wrapped;
    }

    static double glideBetween(float frameTick, float startTick, float endTick, boolean longEase) {
        float progress = (frameTick - startTick) / Math.max(1.0F, endTick - startTick);
        return longEase ? longEaseOut(progress) : linearThenEaseOut(progress);
    }

    private static double linearThenEaseOut(float value) {
        return hermiteEaseOutFromLinear(clamp01(value), 0.64, 1.08);
    }

    private static double longEaseOut(float value) {
        return hermiteEaseOutFromLinear(clamp01(value), 0.36, 1.0);
    }

    private static double hermiteEaseOutFromLinear(double x, double decelStart, double linearSpeed) {
        if (x <= decelStart) {
            return x * linearSpeed;
        }
        double t = (x - decelStart) / (1.0 - decelStart);
        double t2 = t * t;
        double t3 = t2 * t;
        double y0 = decelStart * linearSpeed;
        double m0 = linearSpeed * (1.0 - decelStart);
        double h00 = 2.0 * t3 - 3.0 * t2 + 1.0;
        double h10 = t3 - 2.0 * t2 + t;
        double h01 = -2.0 * t3 + 3.0 * t2;
        double y = h00 * y0 + h10 * m0 + h01;
        return Math.max(0.0, Math.min(1.0, y));
    }

    static float[] zoomShake(float frameTick, float envelope) {
        double e = Math.max(0.0, Math.min(1.0, envelope));
        double verticalWave = Math.sin(frameTick * 0.105) * 0.74 + Math.sin(frameTick * 0.052 + 1.6) * 0.26;
        double horizontalWave = Math.sin(frameTick * 0.105 + 2.1) * 0.78 + Math.sin(frameTick * 0.15 + 0.35) * 0.22;
        double pitchShake = (Math.max(-1.0, Math.min(1.0, verticalWave)) - 1.0) * 0.5 * 1.05 * e;
        double yawShake = horizontalWave * 0.15 * e;
        return new float[] {(float) yawShake, (float) pitchShake};
    }
}
