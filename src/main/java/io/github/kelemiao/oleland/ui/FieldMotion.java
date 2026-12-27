package io.github.kelemiao.oleland.ui;

import io.github.kelemiao.oleland.OlelandConfig;

/** A reversible timeline. Elapsed wall time keeps the path independent of render FPS. */
public final class FieldMotion {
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
    public void aim(boolean target) { aim(target,System.nanoTime()); }
    private void aim(boolean target,long now) {
        if(stamp==0 || forward!=target) { forward=target; origin=phase; stamp=now; }
    }
    public float toward(boolean target) {
        long now=System.nanoTime();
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

    /** Stagger in pose space so reversing midway retraces the same composition. */
    public static float layer(float pose,float bias) {
        float start=Math.clamp((bias-1)*.32f,0f,.72f);
        float p=Math.clamp((pose-start)/(1-start),0f,1f);
        return p/(p+Math.min(bias,1.55f)*(1-p));
    }
}
