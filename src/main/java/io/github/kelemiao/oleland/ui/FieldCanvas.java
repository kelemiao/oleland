package io.github.kelemiao.oleland.ui;

import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.mixin.session.ToastManagerAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;

/** Logical dimensions, independent of the frame buffer. The same inverse transform drives input. */
public final class FieldCanvas implements AutoCloseable {
    public static final int INK=0xff0a1511, NIGHT=0xff080f0d, PAPER=0xffefefeb, WHITE=0xfffafcfb,
            MUTED=0xffb5c7c1, GREY=0xff4c5e62, BLUE=0xff164de5, MINT=0xff70f5b0, LEAF=0xff00874d,
            SUN=0xffffa01c, WARN=0xffffb32f, RED=0xffff3e54, PANEL=0xf4111d19, LINE=0x4291a89f;
    public static final int[] SIGNAL={0xffff407d,0xffffce47,0xff04efc6,0xff58afff};
    private static final Map<String, Identifier> textures = new HashMap<>();
    public final GuiGraphics g;
    public final int w, h, pad, left, right;
    public final float scale;
    private final int top;

    /** Independently timed sheets. Only art turns and scales, about its own centre.
     * The world and the background sheet never translate. */
    public enum Part {
        GROUND(.65f,0,0), GRID(.84f,0,0), ART(1,0,0), HEADER(1.35f,-28,-11),
        BODY(1.85f,35,16), CONTROLS(2.35f,26,22), FOOT(2.95f,15,-9), WORLD(1,0,0);
        final float bias,lift,drift;
        Part(float bias,float lift,float drift){this.bias=bias;this.lift=lift;this.drift=drift;}
    }
    float presence=1, ink=1, offsetX, offsetY, stagger;
    Part part=Part.BODY;
    public void part(Part value) {part(value,0);}
    public void part(Part value,float stagger) {
        part=value;
        this.stagger=stagger;
        float depth=value.bias+3*stagger;
        float remaining=1-FieldMotion.layer(presence,depth);
        ink=FieldMotion.coverage(presence,depth);
        // Quadratic horizontal drift settles first. Keep the fractional tail
        // through the GUI matrix and use precisely this transform for picking.
        float x=value.drift*remaining*remaining, y=value.lift*remaining;
        if(offsetX!=x||offsetY!=y)g.pose().translate(x-offsetX,y-offsetY);
        offsetX=x;
        offsetY=y;
    }
    void scene(float value,Part stage){presence=value;part(stage);}
    private int tint(int color) {
        float opacity=ink;
        if(opacity==1)return color;
        return (Math.round((color>>>24)*opacity)<<24) | (color&0xffffff);
    }

    public static int toastHeight() {
        var toasts=(ToastManagerAccessor) Minecraft.getInstance().getToastManager();
        return toasts.oleland$occupiedSlots().length()*32;
    }

    public float projectY(double ndc) { return (float)((1-ndc)*g.guiHeight()*.5-top)/scale; }

    public static float scale(int w, int h, int gui, int percent) {
        float ratio = (float)w / h;
        float fit = Math.min(w / (ratio < 1.22f ? 600f : 960f), h / 540f);
        float guiBias = Math.clamp((float)Math.sqrt(gui / 3f), .92f, 1.29f);
        // Stacked portrait layout and compact landscape layout have distinct reflow limits.
        float upper = Math.min(w / (ratio < 1.22f ? 364f : 568f), h / (ratio < 1.22f ? 510f : 356f));
        float normal = Math.max(fit * guiBias, Math.min(upper, .97f / Math.max(1,gui)));
        return Math.max(.01f, Math.min(upper, normal * percent / 100f));
    }

    public FieldCanvas(GuiGraphics gui) { this(gui,0); }
    FieldCanvas(GuiGraphics gui,int top) {
        g = gui;
        this.top=top;
        int width = g.guiWidth(), height = g.guiHeight()-top;
        scale = scale(width, height, Minecraft.getInstance().getWindow().getGuiScale(), OlelandConfig.uiScale());
        w = Math.round(width / scale);
        h = Math.round(height / scale);
        pad = Math.clamp(w / 30, 13, 42);
        left = Math.max(pad, (w - 1180) / 2);
        right = w - left;
        g.pose().pushMatrix();
        g.pose().translate(0,top);
        g.pose().scale(scale);
    }

    public void close() { g.pose().popMatrix(); }

    public static boolean chinese() {
        return Minecraft.getInstance().getLanguageManager().getSelected().startsWith("zh");
    }
    public static String tr(String zh, String en) { return chinese() ? zh : en; }
    public static String two(int a) { return a >= 0 && a < 10 ? "0" + a : "" + a; }

    public void box(int x,int y,int width,int height,int color) {
        if(top>0 && y==0 && height==h) {
            int extra=(int)Math.ceil(top/scale);
            y-=extra;
            height+=extra;
        }
        if (width > 0 && height > 0) g.fill(x,y,x+width,y+height,tint(color));
    }
    public void border(int x,int y,int width,int height,int color) {
        box(x,y,width,1,color);
        box(x,y+height-1,width,1,color);
        box(x,y,1,height,color);
        box(x+width-1,y,1,height,color);
    }
    public void line(float x,float y,float x2,float y2,float thick,int color) {
        float dx=x2-x, dy=y2-y;
        if (dx==0 && dy==0) return;
        g.pose().pushMatrix();
        g.pose().translate(x,y);
        g.pose().rotate((float)Math.atan2(dy,dx));
        g.pose().scale((float)Math.hypot(dx,dy),thick);
        g.fill(0,0,1,1,tint(color));
        g.pose().popMatrix();
    }
    public void dot(int x,int y,int r,int color) {
        for (int dy=-r; dy<=r; dy++) {
            int dx=(int)Math.sqrt(r*r-dy*dy);
            box(x-dx,y+dy,2*dx+1,1,color);
        }
    }
    public void grid(boolean light) {
        int color = light ? 0x0e0c3b32 : 0x0e9abbb3;
        int step = Math.clamp(w/14,44,94);
        float dy = step * .8660254f;
        for (float y=0; y<h; y+=dy) line(0,y,w,y,.7f,color);
        int dx=(int)(h*.57735f);
        for (int x=-dx/step*step; x<=w+dx; x+=step) {
            line(x,0,x+dx,h,.65f,color);
            line(x,0,x-dx,h,.65f,color);
        }
    }
    public void image(String name,int x,int y,int width,int height) { image(name,x,y,width,height,0xffffffff); }
    public void image(String name,int x,int y,int width,int height,int tint) {
        if (width<=0 || height<=0) return;
        var id=textures.computeIfAbsent(name, k -> Identifier.fromNamespaceAndPath("oleland","textures/gui/field/"+k+".png"));
        g.blit(RenderPipelines.GUI_TEXTURED,id,x,y,0f,0f,width,height,width,height,tint(tint));
    }
    public void layer(String name,int x,int y,int width,int height,float t,float rise,float turn,float alpha) {
        if(part==Part.ART)t=Math.min(t,ink);
        if(alpha*t<.003f || width<1 || height<1)return;
        float remaining=1-t;
        var pose=g.pose();
        pose.pushMatrix();
        try {
            pose.translate(x+width*.5f,y+height*.5f+rise*remaining);
            pose.rotate(turn*remaining);
            pose.scale(1-.14f*remaining);
            pose.translate(-width*.5f,-height*.5f);
            image(name,0,0,width,height,(Math.round(255*t*alpha)<<24)|0xffffff);
        } finally { pose.popMatrix(); }
    }

    /** Vanilla items have no GUI alpha multiplier. Seat each in its actual cell
     * by growing about the centre rather than drawing a fully opaque floating icon. */
    public void item(net.minecraft.world.item.ItemStack stack,float x,float y,float size) {
        float appear=ink;
        if(appear<.015f)return;
        var pose=g.pose();pose.pushMatrix();
        try {
            pose.translate(x+size*.5f,y+size*.5f);
            pose.scale(size*appear/16f);
            g.renderItem(stack,-8,-8);
        } finally {pose.popMatrix();}
    }

    public void plate(String name,int x,int y,int w,float phase,float alpha) {
        float p=Math.min(phase,ink);
        layer(name+"-0",x,y,w,w*2/3,FieldMotion.layer(p,.68f),10,-.38f,alpha);
        layer(name+"-1",x,y,w,w*2/3,FieldMotion.layer(p,1.72f),w*.085f,.08f,alpha);
        layer(name+"-2",x,y,w,w*2/3,FieldMotion.layer(p,2.7f),w*.15f,-.1f,alpha);
    }

    public float measure(String s,float size) { return FieldType.width(s,size); }
    // Retire glyphs before the incoming page occupies the same baseline.
    // Surfaces keep their complementary opacity throughout the transition.
    private int textTint(int color) {
        if (ink >= 1) return color;
        float t = Math.min(ink, FieldMotion.glyphOpacity(presence));
        return (color & 0xffffff) | Math.round((color >>> 24) * t) << 24;
    }
    public void label(String s,int x,int y,float size,int color,int limit) {
        write(s,x,y,size,color,limit,false,false);
    }
    public void bold(String s,int x,int y,float size,int color,int limit) {
        write(s,x,y,size,color,limit,true,false);
    }
    public void end(String s,int x,int y,float size,int color,int limit) {
        write(s,x,y,size,color,limit,false,true);
    }
    public void center(String s,int x,int y,int width,int height,float size,int color,boolean bold) {
        float fit=Math.min(size,(width-6)/Math.max(.1f,measure(s,1)));
        if(fit<=0)return;
        FieldType.draw(g,s,x+(width-measure(s,fit))/2f,y+(height-fit)/2f,fit,textTint(color),bold);
    }
    private void write(String s,int x,int y,float size,int color,int limit,boolean bold,boolean right) {
        if (limit<=0 || s.isEmpty()) return;
        float fit=Math.min(size,limit/Math.max(.1f,measure(s,1)));
        if(fit<Math.min(9f,size*.78f)) {
            fit=Math.min(9f,size*.78f);
            int low=0, high=s.length();
            while(low<high) {
                int mid=(low+high+1)>>>1;
                if(measure(s.substring(0,mid)+"…",fit)<=limit)low=mid;
                else high=mid-1;
            }
            if(low>0&&Character.isHighSurrogate(s.charAt(low-1))) low--;
            s=s.substring(0,low)+"…";
        }
        FieldType.draw(g,s,right?x-measure(s,fit):x,y+(size-fit)*.5f,fit,textTint(color),bold);
    }
    public void wrap(String s,int x,int y,int max,int size,int lines,int color) {
        for(int row=0;row<lines && !s.isEmpty();row++){
            if(measure(s,size)<=max || row+1==lines) { label(s,x,y,size,color,max); return; }
            int lo=1,hi=s.length();
            while(lo<hi) {
                int mid=(lo+hi+1)>>>1;
                if(measure(s.substring(0,mid),size)<=max)lo=mid;
                else hi=mid-1;
            }
            if(!chinese() && s.lastIndexOf(' ',lo)>lo/2)lo=s.lastIndexOf(' ',lo);
            if(lo<s.length()&&Character.isLowSurrogate(s.charAt(lo)))lo++;
            label(s.substring(0,lo),x,y,size,color,max);
            s=s.substring(lo).stripLeading();
            y+=size+4;
        }
    }
    public void brand(String area,int x,int y,boolean light) {
        int ink=light?INK:WHITE;
        image(light?"mark-light":"mark-dark",x,y,18,18);
        bold("Oleland",x+23,y+1,15,ink,69);
        box(x+90,y+4,1,10,LINE);
        label(area,x+99,y+5,8,ink,Math.min(155,w-x-102));
    }
}
