package io.github.kelemiao.oleland.ui;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.level.ChunkPos;
import static io.github.kelemiao.oleland.ui.FieldCanvas.*;
import static org.lwjgl.glfw.GLFW.*;

/** A read-only 7×7 window. Selecting a tile never requests terrain or touches a server-level chunk. */
public final class ChunkScreen extends FieldScreen {
    private final SandboxSession session=SandboxSession.current();
    private int selected=24;
    private boolean edge;
    private final PageTrack<Boolean> pages=new PageTrack<>();
    public ChunkScreen(Screen parent) { super(parent,tr("区块同步","Chunk sync")); }
    @Override protected boolean reserveNotifications() { return edge; }
    private void move(int x,int z) {
        selected=Math.floorMod(selected%7+x,7)+7*Math.floorMod(selected/7+z,7);
    }
    @Override protected boolean key(int k) {
        switch(k) {
            case GLFW_KEY_LEFT -> move(-1,0);
            case GLFW_KEY_RIGHT -> move(1,0);
            case GLFW_KEY_UP -> move(0,-1);
            case GLFW_KEY_DOWN -> move(0,1);
            case GLFW_KEY_ENTER,GLFW_KEY_V -> {edge=!edge;refresh();}
            case GLFW_KEY_HOME -> selected=24;
            case GLFW_KEY_S -> minecraft.setScreen(new BadgeScreen(this));
            default -> {return false;}
        }
        return true;
    }
    @Override public void onClose() { if(edge)edge=false; else super.onClose(); }
    private int state(int x,int z) {
        if(!session.snapshot().hasChunk(x,z))return 3;
        if(session.waitingForChunk(x,z))return 1;
        return minecraft.level.hasChunk(x,z)?0:2;
    }
    private static int color(int status) {
        return switch(status){ case 0 -> MINT; case 1 -> WARN; case 2 -> MUTED; default -> 0xff899891; };
    }
    private static String name(int status) {
        return switch(status) {
            case 0 -> tr("数据就绪","Ready");
            case 1 -> tr("等待 Servux","Waiting for Servux");
            case 2 -> tr("客户端未加载","Not loaded locally");
            default -> tr("快照外或缺失","Outside snapshot");
        };
    }
    @Override protected void draw(FieldCanvas c) {
        if(session==null||session!=SandboxSession.current()||minecraft.level==null||minecraft.player==null||session.snapshot()==null)return;
        ChunkPos p=minecraft.player.chunkPosition();
        int x=p.x+selected%7-3,z=p.z+selected/7-3;
        pages.draw(c,edge,border->{
            if(border)boundary(c,x,z);
            else map(c,p,x,z);
        });
    }
    private void map(FieldCanvas c,ChunkPos p,int x,int z) {
        int[] cells=new int[49],counts=new int[4];
        for(int i=0;i<49;i++){
            cells[i]=state(p.x+i%7-3,p.z+i/7-3);
            counts[cells[i]]++;
        }
        boolean stack=c.w<568;
        int unit=Math.min(50,Math.min((c.w-(stack?44:302))/7,(c.h-(stack?302:166))/7));
        int size=unit*7, pad=Math.clamp((c.h-7*unit)/7,16,42);
        int panel=stack?c.w:size+pad*2,l=(panel-size)/2,top=stack?94:(c.h-size)/2+11;
        c.part(Part.GROUND);
        c.box(0,0,c.w,c.h,0x43050c09);
        c.box(0,0,panel,stack?top+size+30:c.h,0xf40b1a14);
        c.part(Part.HEADER);
        c.bold("///    C H U N K    S Y N C",l,top-79,9,WHITE,size);
        c.bold(tr("区块同步","Chunk sync"),l,top-63,27,WHITE,size);
        c.label(two(counts[0])+tr("  就绪","  Ready"),l,top-26,10,MINT,size/3);
        c.label(two(counts[1])+tr("  等待","  Pending"),l+size/3,top-26,10,WARN,size/3);
        c.end(two(counts[2]+counts[3])+tr("  未加载","  Unloaded"),l+size,top-26,10,MUTED,size/3);
        for(int i=0;i<49;i++){
            c.part(Part.BODY);
            int idx=i,tx=l+i%7*unit,ty=top+i/7*unit,s=cells[i];
            boolean hot=hit(tx,ty,unit,unit,()->selected=idx);
            c.box(tx,ty,unit-1,unit-1,s==0?0xff135337:s==1?WARN:s==2?0xff293431:0xff16201e);
            c.center(i==24?"◆":s==0?"·":s==1?"◷":s==2?"Ⅱ":"–",tx,ty,unit-1,unit-1,13,s==1?INK:color(s),false);
            if(hot||selected==i)c.border(tx,ty,unit-1,unit-1,WHITE);
            if(selected==i)c.border(tx+1,ty+1,unit-3,unit-3,WHITE);
        }
        c.label(tr("◆  当前区块      北 ↑        7 × 7","◆  Player      N ↑        7 × 7"),l,top+size+7,10,WHITE,size);
        int status=cells[selected], w=stack?Math.min(342,c.w-20):Math.min(328,c.w-panel-30);
        int a=stack?(c.w-w)/2:panel+15,b=stack?top+size+34:c.h/2-77;
        c.part(Part.CONTROLS);
        c.box(a,b,w,140,PAPER);
        c.box(a,b,42,24,color(status));
        c.center(two(selected+1),a,b,42,24,15,INK,true);
        c.end("CHUNK    /    X "+x+"    Z "+z,a+w-13,b+10,10,INK,w-60);
        c.bold(name(status),a+13,b+32,21,INK,w-26);
        c.label("X "+(x*16)+" … "+(x*16+15)+"      Z "+(z*16)+" … "+(z*16+15),a+13,b+61,11,GREY,w-26);
        c.label(tr("待同步  ","Waiting  ")+session.inFull().waiting()+"     /     "+tr("已采集区块  ","Captured  ")+session.snapshot().chunkCount(),a+13,b+79,11,GREY,w-26);
        button(c,tr("[V] 边界","[V] Border"),a+13,b+101,w/2-19,27,INK,WHITE,()->edge=true);
        button(c,tr("[S] 提示设置","[S] HUD"),a+w/2+3,b+101,w/2-16,27,INK,WHITE,()->minecraft.setScreen(new BadgeScreen(this)));
        footer(c,tr("沙盒工具    方向键 选择    Home 回到中心","Tools    Arrows Select    Home Center"),false);
    }
    private void boundary(FieldCanvas c,int x,int z) {
        var face=minecraft.player.getDirection();
        int dx=face.getStepX(),dz=face.getStepZ();
        int a=(-dz),b=dx;
        int mid=c.w/2,w=Math.min(283,mid-14),top=Math.min(90,c.h/5);
        c.part(Part.GROUND);
        c.box(0,0,c.w,c.h,0x40071612);
        c.part(Part.HEADER);
        c.box(c.left,18,Math.min(285,c.w-2*c.left),28,PAPER);
        int plane=minecraft.player.getBlockY();
        c.bold(tr("沙盒中    /    区块边界    /    ","Sandbox    /    Border    /    ")+face.getName()+"    Y "+plane,c.left+8,26,11,INK,264);
        c.part(Part.WORLD);
        WorldGuide.chunk(c,x,z,plane,color(state(x,z)),a,b);
        WorldGuide.chunk(c,x+a,z+b,plane,color(state(x+a,z+b)),-a,-b);
        c.part(Part.BODY);
        for(int i=0;i<2;i++) {
            int cx=x+i*a,cz=z+i*b,s=state(cx,cz),left=mid+(i==0?-w-4:4);
            int color=color(s),ink=i==0?INK:WHITE;
            c.box(left,top,w,64,i==0?PAPER:PANEL);
            c.box(left,top,w,3,color);
            c.label("X "+cx+"     Z "+cz,left+9,top+10,11,ink,w-18);
            c.bold(name(s),left+9,top+32,19,i==0?ink:color,w-18);
        }
        int at=a!=0?(a>0?x+1:x)*16:(b>0?z+1:z)*16;
        c.part(Part.FOOT);
        c.box(mid-55,c.h-86,110,24,INK);
        c.center((a!=0?"X  ":"Z  ")+at,mid-55,c.h-86,110,24,13,WARN,true);
        footer(c,tr("区块地图     方向键 切换区块","Map     Arrows Change chunk"),false);
    }
}
