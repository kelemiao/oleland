package io.github.kelemiao.oleland.ui;

import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.sandbox.SandboxHud;
import net.minecraft.client.gui.screens.Screen;

import static io.github.kelemiao.oleland.ui.FieldCanvas.*;
import static org.lwjgl.glfw.GLFW.*;

/** Fits against the live HUD, never substitutes a mock scoreboard or player. */
public final class BadgeScreen extends FieldScreen {
    private boolean hidden;
    private final PageTrack<Boolean> pages=new PageTrack<>();
    @Override protected boolean reserveNotifications() { return !hidden; }
    public BadgeScreen(Screen parent) { super(parent,tr("标识校准","HUD fitting")); }
    private void move(int delta) { OlelandConfig.setBadge(Math.floorMod(OlelandConfig.hudPosition()+delta,6),OlelandConfig.hudSize()); }
    private void size(int delta) { OlelandConfig.setBadge(OlelandConfig.hudPosition(),Math.floorMod(OlelandConfig.hudSize()+delta,3)); }
    private void zoom(int delta) { OlelandConfig.setScale(OlelandConfig.uiScale()+delta); }
    @Override protected boolean key(int code) {
        switch(code) {
            case GLFW_KEY_UP, GLFW_KEY_DOWN -> move(3);
            case GLFW_KEY_LEFT -> move(-1);
            case GLFW_KEY_RIGHT -> move(1);
            case GLFW_KEY_Q -> size(-1);
            case GLFW_KEY_E -> size(1);
            case GLFW_KEY_MINUS, GLFW_KEY_KP_SUBTRACT -> zoom(-10);
            case GLFW_KEY_EQUAL, GLFW_KEY_KP_ADD -> zoom(10);
            case GLFW_KEY_V, GLFW_KEY_SPACE -> hidden=!hidden;
            default -> {return false;}
        }
        return true;
    }
    @Override protected void draw(FieldCanvas c) {
        c.part(Part.GROUND);
        if(minecraft.level==null){c.box(0,0,c.w,c.h,NIGHT);c.grid(false);}
        c.part(Part.WORLD);
        SandboxHud.badge(c,OlelandConfig.hudPosition(),OlelandConfig.hudSize(),true);
        pages.draw(c,hidden,preview->panel(c,preview));
    }
    private void panel(FieldCanvas c,boolean preview) {
        if(preview){ hit(0,0,c.w,c.h,()->hidden=false);return; }
        int w=Math.min(c.w-24,506), x=(c.w-w)/2,y=c.h/2-126;
        c.part(Part.BODY);
        c.box(x,y,w,252,PANEL);
        c.box(x,y,w,2,MINT);
        c.part(Part.HEADER);
        c.bold(title.getString(),x+16,y+13,20,WHITE,w-120);
        button(c,tr("完成","Done"),x+w-86,y+10,70,26,MINT,INK,this::onClose);
        c.part(Part.CONTROLS);
        for(int i=0;i<6;i++){
            int n=i,bw=(w-31)/3;
            boolean active=OlelandConfig.hudPosition()==i;
            String label=new String[]{tr("左上","Top left"),tr("居上","Top"),tr("右上","Top right"),
                    tr("左下","Bottom left"),tr("居下","Bottom"),tr("右下","Bottom right")}[i];
            button(c,label,x+15+(i%3)*bw,y+46+(i/3)*28,bw-2,26,active?MINT:0xff22302a,active?INK:WHITE,()->move(n-OlelandConfig.hudPosition()));
        }
        for(int i=0;i<2;i++){
            int row=y+111+i*30,id=i;
            c.label(i==0?tr("标识字号   Q / E","Badge size   Q / E"):tr("界面缩放   − / +","UI scale   − / +"),x+17,row+5,12,WHITE,w-186);
            button(c,"−",x+w-164,row,33,25,INK,MINT,()->{if(id==0)size(-1);else zoom(-10);});
            c.center(i==0?new String[]{tr("小","Small"),tr("中","Medium"),tr("大","Large")}[OlelandConfig.hudSize()]:
                    OlelandConfig.uiScale()+"%",x+w-131,row,83,25,13,WHITE,true);
            button(c,"+",x+w-48,row,33,25,INK,MINT,()->{if(id==0)size(1);else zoom(10);});
        }
        button(c,tr("减少动效  ","Less motion  ")+(OlelandConfig.reduceMotion()?"ON":"OFF"),x+15,y+176,w/2-18,27,0xff24352d,WHITE,
                ()->OlelandConfig.setReduceMotion(!OlelandConfig.reduceMotion()));
        button(c,tr("V  试戴 · 点击恢复","V  Preview · Click to return"),x+w/2+2,y+176,w/2-17,27,0xff24352d,WHITE,()->hidden=true);
        c.part(Part.FOOT);
        c.label(OlelandConfig.sandboxHud()?tr("将自动避让可见的原版 HUD，位置偏好保持不变。","Adjusts for vanilla HUD elements without moving your anchor."):
                tr("当前标识已关闭，仅在此处试戴。","The badge is off. This is a preview."),x+15,y+221,11,MUTED,w-30);
    }
}
