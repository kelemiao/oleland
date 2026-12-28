package io.github.kelemiao.oleland.ui;

import io.github.kelemiao.oleland.OlelandConfig;

/** A reversible timeline. Elapsed wall time keeps the path independent of render FPS. */
public final class FieldMotion {
    // All painters in a composed frame sample the same instant, including retiring siblings.
    // The UI is confined to Minecraft's render thread. Preserve the outer time on nested draws.
    private static long frame;
    static long beginFrame() {
        long previous = frame;
        if (previous == 0) frame = System.nanoTime();
        return previous;
    }
    static void endFrame(long previous) { frame = previous; }
    public static long now() { return frame == 0 ? System.nanoTime() : frame; }

    public static float follow(long previous, long now, int millis) {
        if (previous == 0 || OlelandConfig.reduceMotion()) return 1;
        return (float) -Math.expm1(-Math.max(0L, now - previous) / (millis * 1_000_000.0));
    }

    private final long duration;
    private long stamp;
    private float phase,origin;
    private boolean forward;

    public FieldMotion(int millis) { duration = millis * 1_000_000L; }

    public FieldMotion(int millis,float initial) {
        this(millis);
        phase=initial;
        forward=initial>=1;
    }

    /** Retarget from the last displayed pose, not an extrapolated (unseen) pose.
     * At low FPS there may be a long interval between the last frame and a key event. */
    public void aim(boolean target) { aim(target,now()); }
    private void aim(boolean target,long now) {
        if(stamp==0 || forward!=target) { forward=target; origin=phase; stamp=now; }
    }
    public float toward(boolean target) {
        long now=now();
        aim(target,now);
        float end=target?1:0;
        if(OlelandConfig.reduceMotion()) origin=phase=end;
        if(phase==end)return phase;
        float t=out((now-stamp)/(float)duration);
        phase=target?origin+(1-origin)*t:origin*(1-t);
        return phase;
    }

    public static int mix(int a,int b,float t) {
        int result=0;
        for(int shift=0;shift<=24;shift+=8) {
            int x=(a>>>shift)&255,y=(b>>>shift)&255;
            result|=Math.round(x+(y-x)*t)<<shift;
        }
        return result;
    }

    /** Ease elapsed time once per journey, including a reversal from an intermediate pose. */
    public static float out(float elapsed) {
        double t=Math.clamp(elapsed,0f,1f);
        return (float)(Math.expm1(-6.4*t)/Math.expm1(-6.4));
    }

    /**
     * Remap the start of the exponential curve into time. Each unit of depth
     * delays the layer by 9% of the journey, capped so even the last row lands.
     * Both directions visit exactly the same pose on an interrupted transition.
     */
    public static float layer(float pose,float depth) {
        if (pose <= 0 || pose >= 1) return Math.clamp(pose, 0f, 1f);
        float start = depth <= 1 ? 0 : out(Math.min(.24f, .09f * (depth - 1)));
        float p = Math.max(0f, (pose - start) / (1 - start));
        return depth < 1 ? p / (p + depth * (1 - p)) : p;
    }

    /** Glyphs belong to the page with a majority of the scene weight.
     * At the crossover neither page's text occupies the other's baseline. */
    public static float glyphOpacity(float presence) {
        float t = Math.clamp((presence - .5f) * 2f, 0f, 1f);
        return t * t * (3 - 2 * t);
    }

    // Complementary coverage: A and B retain a combined weight of 1 even
    // when neither late layer has started moving at the transition midpoint.
    public static float coverage(float pose, float depth) {
        if (depth <= 1 || pose <= 0 || pose >= 1) return pose;
        float pair = (1 + layer(pose, depth) - layer(1 - pose, depth)) * .5f;
        return .6f * pose + .4f * pair;
    }
}
