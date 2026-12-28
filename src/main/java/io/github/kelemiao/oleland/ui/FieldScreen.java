package io.github.kelemiao.oleland.ui;

import io.github.kelemiao.oleland.OlelandConfig;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static io.github.kelemiao.oleland.ui.FieldCanvas.*;

/** All hit areas are declared next to the graphics that own them. No stale widget positions on resize. */
public abstract class FieldScreen extends Screen {
    protected final Screen parent;
    protected int mx, my;
    protected boolean moved;
    private float scale = 1;
    private int inset;
    private float dragX,dragY;
    private FieldCanvas canvas;
    private final FieldMotion travel;
    private FieldScreen returning;
    private boolean entered, closingToWorld;
    private int lastX, lastY;
    private int focus = -1;
    private long changed = System.nanoTime();
    private final List<Hit> hits = new ArrayList<>();
    private record Hit(float x,float y,int w,int h,float dx,float dy,Runnable action) {
        boolean contains(float px,float py) { return px>=x && px<x+w && py>=y && py<y+h; }
    }
    protected FieldScreen(Screen parent, String title) {
        super(Component.literal(title));
        this.parent = parent;
        FieldScreen closing=parent instanceof FieldScreen back?back.returning:null;
        travel=closing!=null && closing.getClass()==getClass()?closing.travel:new FieldMotion(470);
        if(closing!=null && travel==closing.travel)travel.aim(true);
        if(parent instanceof FieldScreen back && closing!=null && closing.getClass()==getClass())back.returning=null;
    }
    @Override protected void init() { hits.clear(); focus=-1; release(); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() {
        if(parent==null && !OlelandConfig.reduceMotion()) {
            closingToWorld=true;travel.aim(false);hits.clear();release();return;
        }
        if (parent instanceof FieldScreen back && !OlelandConfig.reduceMotion()) {
            travel.aim(false);
            back.returning=this;
        }
        minecraft.setScreen(parent);
    }
    @Override public void renderBackground(GuiGraphics g,int x,int y,float tick) {}
    protected abstract void draw(FieldCanvas c);
    protected boolean blur() { return false; }
    protected boolean reserveNotifications() { return false; }
    protected boolean key(int code) { return false; }
    protected boolean wheel(int direction) { return false; }
    protected boolean drag(int x,int y) { return false; }
    protected void release() {}
    @Override public boolean mouseDragged(MouseButtonEvent event,double dx,double dy) {
        return !closingToWorld && event.button()==0
                && drag((int)(event.x()/scale-dragX),(int)((event.y()-inset)/scale-dragY));
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        release();
        return true;
    }
    protected void refresh() { hits.clear();focus=-1; changed=System.nanoTime(); }
    protected float phase(int ms) {
        return OlelandConfig.reduceMotion()?1:Math.clamp((FieldMotion.now()-changed)/(ms*1_000_000f),0f,1f);
    }
    protected float progress(int ms) {
        return FieldMotion.out(phase(ms));
    }

    @Override public final void render(GuiGraphics g,int x,int y,float delta) {
        long previous=FieldMotion.beginFrame();
        try {
            renderScene(g,x,y);
        } finally {
            FieldMotion.endFrame(previous);
        }
    }

    private void renderScene(GuiGraphics g,int x,int y) {
        if (blur() && minecraft.level!=null) renderBlurredBackground(g);
        if(closingToWorld){
            float p=travel.toward(false);
            // Release game input once the remaining overlay is below one alpha step.
            if(p<=.65f/255f){minecraft.setScreen(null);return;}
            compose(g,x,y,false,p,true);return;
        }
        compose(g,x,y,true,1,true);
    }

    // Stable page coordinates: no moving viewport, scissor seam or edge glyph.
    // Keep the currently visible ancestor (including a retiring sibling) when a
    // second navigation arrives before the first one has settled.
    private void compose(GuiGraphics g,int x,int y,boolean live,float weight,boolean includeReturn) {
        if(weight<=.001f)return;
        if(includeReturn && returning!=null) {
            FieldScreen old=returning;
            float t=old.travel.toward(false);
            if(t>0) {
                compose(g,x,y,live,weight*(1-t),false);
                old.layer(g,x,y,false,weight*t);
                return;
            }
            returning=null;
        }
        if(!entered && !closingToWorld) {
            float t=travel.toward(true);
            if(t<1) {
                if(parent instanceof FieldScreen back)back.compose(g,x,y,false,weight*(1-t),true);
                layer(g,x,y,live,weight*t);
                return;
            }
            entered=true;
        }
        layer(g,x,y,live,weight);
    }

    private void layer(GuiGraphics g,int x,int y,boolean live,float weight) {
        hits.clear();
        if(weight<=.001f)return;
        inset=reserveNotifications()?Math.min(g.guiHeight()/3,toastHeight()):0;
        boolean oldPassive=passive;
        try (var c = new FieldCanvas(g,inset)) {
            canvas=c;
            c.scene(weight,FieldCanvas.Part.BODY);
            passive=!live;
            scale=c.scale;
            moved=live && (x!=lastX || y!=lastY);
            lastX=x; lastY=y;
            mx=live?(int)(x/scale):-10000;
            my=(int)((y-inset)/scale);
            draw(c);
            if(focus>=hits.size())focus=-1;
            if(live && focus>=0) {
                var h=hits.get(focus);
                c.part(FieldCanvas.Part.WORLD);
                int left=Math.round(h.x),top=Math.round(h.y);
                c.border(left-2,top-2,h.w+4,h.h+4,INK);
                c.border(left-3,top-3,h.w+6,h.h+6,SUN);
            }
        } finally {canvas=null;passive=oldPassive;}
    }

    private boolean passive;

    /** An interrupted A→B→C retains both outgoing pictures at their displayed
     * weights. Pages keep their original painter order during a reversal. */
    protected final class PageTrack<T> {
        private final java.util.LinkedHashMap<T,FieldMotion> tracks=new java.util.LinkedHashMap<>();
        public PageTrack() {}
        public void draw(FieldCanvas c,T target,Consumer<T> paint) {
            if(tracks.isEmpty())tracks.put(target,new FieldMotion(470,1));
            tracks.computeIfAbsent(target,k->new FieldMotion(470));
            // Multiple interrupted journeys can have different start stamps.
            // Normalize their displayed weights so at most one owns the text.
            var poses=new java.util.LinkedHashMap<T,Float>();
            float total=0;
            for(var e:tracks.entrySet()) {
                float p=e.getValue().toward(target.equals(e.getKey()));
                poses.put(e.getKey(),p);
                total+=p;
            }
            float normalization=Math.max(1,total);
            var it=tracks.entrySet().iterator();
            float outer=c.presence, stagger=c.stagger;
            var stage=c.part;
            boolean oldPassive=passive, oldMoved=moved;
            try {
                while(it.hasNext()) {
                    var e=it.next();
                    boolean live=target.equals(e.getKey());
                    float p=poses.get(e.getKey());
                    if(p<=.001f){if(!live)it.remove();continue;}
                    c.scene(outer*p/normalization,FieldCanvas.Part.BODY);
                    passive=oldPassive||!live;moved=oldMoved&&!passive;
                    paint.accept(e.getKey());
                }
            } finally { c.presence=outer;c.part(stage,stagger);passive=oldPassive;moved=oldMoved; }
        }
    }

    protected boolean over(int x,int y,int w,int h) {
        if (passive || canvas==null || canvas.ink<.30f) return false;
        float px=mx-canvas.offsetX, py=my-canvas.offsetY;
        return px>=x && px<x+w && py>=y && py<y+h;
    }
    protected boolean hit(int x,int y,int w,int h,Runnable action) {
        if(passive||canvas==null||canvas.ink<.30f||w<=0||h<=0)return false;
        boolean active=hits.size()==focus || over(x,y,w,h);
        hits.add(new Hit(x+canvas.offsetX,y+canvas.offsetY,w,h,canvas.offsetX,canvas.offsetY,action));
        return active;
    }
    private final java.util.Map<String,FieldMotion> highlights=new java.util.LinkedHashMap<>() {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String,FieldMotion> entry) {
            return size()>96;
        }
    };
    protected float highlight(String key,boolean active) {
        if(passive)return 0;
        var motion=highlights.get(key);
        if(motion==null) {
            if(!active)return 0;
            highlights.put(key,motion=new FieldMotion(145));
        }
        return motion.toward(active);
    }

    protected void button(FieldCanvas c,String s,int x,int y,int w,int h,int bg,int fg,Runnable action) {
        boolean hot=hit(x,y,w,h,action);
        c.box(x,y,w,h,bg);
        float glow=highlight(s+"@"+x,hot);
        if(glow>0) {
            c.border(x,y,w,h,FieldMotion.mix(fg&0xffffff,fg,glow));
            c.box(x,y,Math.round(w*glow/3),2,fg);
        }
        c.center(s,x+2,y,w-4,h,Math.min(13,h*.48f),fg,true);
    }
    protected void primary(FieldCanvas c,String s,String sub,int x,int y,int w,int h,int bg,int fg,Runnable action) {
        boolean hot=hit(x,y,w,h,action);
        c.box(x,y,w,h,bg);
        float glow=highlight(sub+"@"+x,hot);
        int ax=x+13+Math.round(glow*4),ay=y+h/2;
        c.line(ax-5,ay-5,ax+6,ay+6,1.8f,fg);
        c.box(ax-4,ay+5,11,2,fg);
        c.box(ax+5,ay-5,2,12,fg);
        c.end(s,x+w-11,y+h/2-10,14,fg,w-42);
        c.end(sub,x+w-11,y+h/2+6,7,fg,w-42);
        if(glow>0)c.box(x,y,Math.round(w*glow),2,fg);
    }
    protected void footer(FieldCanvas c,String hints,boolean light) {
        var previous=c.part;
        c.part(FieldCanvas.Part.FOOT);
        int y=c.h-31;
        c.box(c.left,y,30,15,light?INK:WHITE);
        c.center("Esc",c.left,y,30,15,10,light?WHITE:INK,true);
        c.label(hints,c.left+37,y+2,11,light?INK:WHITE,c.right-c.left-37);
        hit(c.left,y-4,34,23,this::onClose);
        c.part(previous);
    }
    protected void backdrop(FieldCanvas c) {
        c.part(FieldCanvas.Part.GROUND);
        if(minecraft.level==null) c.box(0,0,c.w,c.h,NIGHT);
        c.box(0,0,c.w,c.h,0x91061015);
        c.part(FieldCanvas.Part.GRID);c.grid(false);c.part(FieldCanvas.Part.BODY);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event,boolean twice) {
        if(closingToWorld)return true;
        if(event.button()!=0) return false;
        mx=(int)(event.x()/scale);
        my=(int)((event.y()-inset)/scale);
        focus=-1;
        for(int i=hits.size()-1;i>=0;i--) {
            Hit area=hits.get(i);
            if (area.contains((float)event.x()/scale,(float)(event.y()-inset)/scale)) {
                dragX=area.dx;dragY=area.dy;
                mx=(int)(event.x()/scale-dragX);
                my=(int)((event.y()-inset)/scale-dragY);
                hits.clear();
                area.action.run();
                return true;
            }
        }
        return true;
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy) {
        return !closingToWorld && dy!=0 && wheel(dy<0?1:-1);
    }
    @Override public boolean keyPressed(KeyEvent event) {
        if(closingToWorld)return true;
        int k=event.key();
        if (k==GLFW.GLFW_KEY_ESCAPE) { onClose(); return true; }
        if (k==GLFW.GLFW_KEY_TAB && !hits.isEmpty()) {
            boolean reverse=(event.modifiers()&GLFW.GLFW_MOD_SHIFT)!=0;
            focus=Math.floorMod(focus<0?(reverse?hits.size()-1:0):focus+(reverse?-1:1),hits.size());
            return true;
        }
        if(k==GLFW.GLFW_KEY_KP_ENTER)k=GLFW.GLFW_KEY_ENTER;
        if(focus>=0 && focus<hits.size() && (k==GLFW.GLFW_KEY_ENTER || k==GLFW.GLFW_KEY_SPACE)) {
            hits.get(focus).action.run();
            return true;
        }
        focus=-1;
        hits.clear();
        return key(k);
    }
}
