package io.github.kelemiao.oleland.ui;

import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.compat.OlelandConfigScreen;
import io.github.kelemiao.oleland.compat.OlelandExitScreen;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import net.minecraft.client.gui.screens.Screen;
import static io.github.kelemiao.oleland.ui.FieldCanvas.*;
import static org.lwjgl.glfw.GLFW.*;

public final class ToolScreen extends FieldScreen {
    private static final String[] ART={"trace","sync","settings","exit"};
    private static final String[] EN={"SIGNAL TRACE","CHUNK SYNC","PREFERENCES","EXIT SANDBOX"};
    private static final int[] DARK={0xff60efa4,0xff4bdfd4,0xff90acff,0xffffaf38};
    private static final int[] LIGHT={0xff008254,0xff047575,0xff3451c8,0xffba4600};
    private static final int[] DX={0,1,0,-1},DY={-1,0,1,0};
    private final String[] names={tr("红石调试","Signals"),tr("区块同步","Chunks"),tr("沙盒设置","Settings"),tr("离开沙盒","Leave")};
    private final String[] brief={tr("红石","Trace"),tr("同步","Sync"),tr("设置","Setup"),tr("离开","Exit")};
    private final String[] info={tr("查看信号变化，定位机器第一次错拍","Trace signal changes and find the first difference"),
            tr("检查区块边界与数据接管状态","Inspect chunk borders and sync status"),
            tr("调整模拟、同步和界面显示","Adjust simulation, networking and display"),
            tr("保存实验结果，回到原世界","Export a schematic and return to the original world")};
    private boolean title, ring;
    private int selected;
    private final FieldMotion wheelMotion=new FieldMotion(380);
    private final FieldMotion coverMotion=new FieldMotion(1080);
    private final PageTrack<Integer> pages=new PageTrack<>();
    private final PageTrack<Integer> captions=new PageTrack<>();
    private float wheelPhase, cursor, angle;
    private long lastFrame;
    private final FieldMotion[] weights=new FieldMotion[4];
    public ToolScreen(Screen parent,boolean title) {
        super(parent,tr("沙盒工具","Sandbox tools"));
        this.title=title;coverMotion.aim(title);
        selected=active()?0:2;
        cursor=angle=selected;
        for(int i=0;i<4;i++)weights[i]=new FieldMotion(470,i==selected?1:0);
    }
    private boolean active() { return SandboxManager.state()==SandboxManager.State.ACTIVE; }
    private boolean enabled(int i) { return i==2 || active(); }
    @Override protected boolean reserveNotifications() { return !ring && !title && OlelandConfig.directions(); }
    private void select(int i) {
        int next=Math.floorMod(i,4);
        if(next!=selected){ selected=next; refresh(); }
    }
    private void open(int i) {
        if(title) { title=false; coverMotion.aim(false); refresh(); return; }
        select(i);
        if(!enabled(i))return;
        minecraft.setScreen(switch(i) {
            case 0 -> new SignalScreen(this);
            case 1 -> new ChunkScreen(this);
            case 2 -> new OlelandConfigScreen(this);
            default -> new OlelandExitScreen(this);
        });
    }
    @Override protected boolean wheel(int d) { if(!title)select(selected+d); return true; }
    @Override protected boolean key(int k) {
        boolean byDir=OlelandConfig.directions() || ring;
        if(k==GLFW_KEY_ENTER || k==GLFW_KEY_SPACE)open(selected);
        else if(title)return false;
        else switch(k) {
            case GLFW_KEY_V -> {ring=false;wheelMotion.aim(false); OlelandConfig.setDirections(!OlelandConfig.directions());refresh();}
            case GLFW_KEY_G -> {ring=!ring;wheelMotion.aim(ring);refresh();}
            case GLFW_KEY_UP -> select(byDir?0:selected-1);
            case GLFW_KEY_RIGHT -> select(byDir?1:selected+1);
            case GLFW_KEY_DOWN -> select(byDir?2:selected+1);
            case GLFW_KEY_LEFT -> select(byDir?3:selected-1);
            case GLFW_KEY_1,GLFW_KEY_2,GLFW_KEY_3,GLFW_KEY_4 -> open(k-GLFW_KEY_1);
            default -> {return false;}
        }
        return true;
    }

    @Override protected void draw(FieldCanvas c) {
        long now=FieldMotion.now();
        float blend=FieldMotion.follow(lastFrame,now,65);
        lastFrame=now;
        cursor+=(selected-cursor)*blend;
        float turn=selected-angle;
        angle+=(turn>2?turn-4:turn< -2?turn+4:turn)*blend;
        if(angle<0)angle+=4;
        if(angle>=4)angle-=4;
        wheelPhase=wheelMotion.toward(ring);
        // The cover has its own reversible clock. Entering via the tools shortcut
        // must not play the six layers while the cover is still hidden.
        float intro=coverMotion.toward(title);
        pages.draw(c,title?0:ring?3:OlelandConfig.directions()?1:2,mode->{
            if(mode==0) {
                c.part(Part.GROUND);
                c.box(0,0,c.w,c.h,PAPER);
                cover(c,intro);
            } else {
                menu(c,mode==3,mode==1);
            }
        });
    }

    private void menu(FieldCanvas c,boolean ring,boolean light) {
        c.part(Part.GROUND);
        if(ring) c.box(0,0,c.w,c.h,0x50050d0a);
        else c.box(0,0,c.w,c.h,light?PAPER:NIGHT);
        if(!ring) {
            c.part(Part.GRID);
            c.grid(light);
            c.part(Part.HEADER);
            c.brand("S A N D B O X     /     T O O L S",c.left,20,light);
            hit(c.left,15,90,30,()->{title=true;coverMotion.aim(true);refresh();});
        }
        int w=c.right-c.left;
        boolean stack=w<516;
        int color=(light?LIGHT:DARK)[selected], ink=light?INK:WHITE;
        int navY=c.h-Math.clamp(c.h/4,90,135);
        int mid=ring?c.h/2:light?(c.h-18)/2:navY/2+20;
        int textX=c.left+(!stack&&!light?w/30:0);
        int textW=stack?w:light?w/5:ring?w/4:w*35/100;
        int ty=stack?58:mid-Math.min(88,mid-54);
        if(!ring) {
            c.part(Part.ART);
            int iw=stack?Math.min(w,(c.h-238)*3/2):Math.min(light?w/2:w*62/100,(mid-16)*3);
            int ix=stack?c.w/2-iw/2:light?c.left+w*21/100:c.right-iw;
            int iy=stack?150:mid-iw/3;
            for(int i=0;i<4;i++) {
                float weight=weights[i].toward(selected==i);
                if(weight<.004f)continue;
                int shrink=Math.round(iw*.045f*(1-weight));
                int rise=Math.round((1-weight)*iw*.035f);
                c.plate(ART[i]+(light?"-light":"-dark"),ix+shrink/2,iy+shrink/3+rise,
                        iw-shrink,weight,1);
            }
            hit(ix,iy,iw,iw*2/3,()->open(selected));
        }
        c.part(Part.HEADER);
        captions.draw(c,selected,index->{
            c.part(Part.HEADER);
            String caption=enabled(index)?info[index]:tr("进入沙盒后可用","Enter a sandbox to use this tool");
            int tint=(light?LIGHT:DARK)[index];
            if(stack) {
                c.bold(names[index],textX,ty,28,ink,textW-58);
                c.image("glyph-"+ART[index],c.right-45,ty,42,42,tint);
                c.bold(EN[index],textX,ty+36,11,tint,textW);
                c.label(caption,textX,ty+55,12,ink,textW);
            } else if(light) {
                c.bold("T O O L    /    "+two(index+1),textX,ty,11,tint,textW);
                c.bold(brief[index],textX,ty+27,Math.min(78,textW/2),ink,textW);
                c.label(EN[index],textX,ty+113,13,tint,textW);
                c.wrap(caption,textX,ty+139,textW,11,2,ink);
            } else {
                c.image("glyph-"+ART[index],textX,ty,42,42,tint);
                c.bold(EN[index],textX+50,ty+26,10,tint,textW-52);
                c.bold(ring?brief[index]:names[index],textX,ty+54,46,WHITE,textW);
                c.wrap(caption,textX,ty+109,textW,12,2,MUTED);
                if(ty+166<navY&&!ring)c.bold("///     "+two(index+1)+"    /    04",textX,ty+149,11,tint,textW);
            }
        });
        c.part(Part.CONTROLS);
        if(ring||light&&!stack) {
            int radius=ring?Math.min(c.h/3,(stack?w/2-12:w/4-12)):Math.min(w/7,c.h/3);
            int cx=ring?c.w/2:c.right-radius;
            int cy=stack?c.h/2+38:mid;
            if(stack)radius=Math.min(radius,(c.h-220)/2);
            compass(c,cx,cy,radius,light);
        } else {
            int sw=w/4;
            for(int i=0;i<4;i++) {
                c.part(Part.CONTROLS,i*.04f);
                int idx=i, x=c.left+i*sw, fg=selected==i?color:enabled(i)?ink:MUTED;
                hit(x,navY,sw-4,47,()->open(idx));
                if(moved && over(x,navY,sw-4,47))select(i);
                c.box(x,navY,sw-8,1,LINE);
                if(selected==i) {
                    c.box(c.left+Math.round(sw*cursor),navY,(int)(sw*(.36+.15*Math.abs(cursor-selected))),4,fg);
                    c.dot(x+sw-9,navY,3,SUN);
                }
                c.label(two(i+1),x,navY+19,10,fg,18);
                c.bold(names[i],x+21,navY+17,14,fg,sw-30);
            }
        }
        footer(c,tr("返回      方向键 选择     Enter 打开     V 布局     G 轮盘",
                "Back     Arrows Select    Enter Open    V Layout    G Wheel"),light);
    }

    private void compass(FieldCanvas c,int cx,int cy,int r,boolean light) {
        boolean radial=!light;
        int full=r;
        if(radial) {
            r=Math.round(full*wheelPhase);
            if(r<4)return;
            final int reach=r;
            int inner=r*42/100;
            float vx=mx-c.offsetX-cx,vy=my-c.offsetY-cy;
            if(moved && Math.hypot(vx,vy)>inner && Math.hypot(vx,vy)<r+14)
                select(Math.abs(vx)>Math.abs(vy)?(vx>0?1:3):(vy>0?2:0));
            hit(cx-r,cy-r,2*r,2*r,()->{
                int dx=mx-cx,dy=my-cy;
                if(Math.hypot(dx,dy)>=inner && Math.hypot(dx,dy)<=reach)
                    open(Math.abs(dx)>Math.abs(dy)?(dx>0?1:3):(dy>0?2:0));
            });
            for(int i=-r;i<=r;i++) {
                int outer=(int)Math.sqrt(r*r-i*i);
                int cut=Math.abs(i)>=inner?0:(int)Math.sqrt(inner*inner-i*i);
                c.box(cx-outer,cy+i,outer-cut,1,0xb1081512);
                c.box(cx+cut,cy+i,outer-cut,1,0xb1081512);
            }
            for(int i=0;i<144;i++) {
                double a=i*Math.PI/72;
                float dx=(float)Math.sin(a),dy=-(float)Math.cos(a);
                int len=Math.round((i%9==0?10:4)*FieldMotion.layer(wheelPhase,1.24f));
                c.line(cx+dx*r,cy+dy*r,cx+dx*(r+len),cy+dy*(r+len),1,0x99ffffff);
                double b=a+Math.PI/72;
                boolean active=Math.abs(Math.IEEEremainder(i-36*angle,144))<18;
                float arc=r*.9f;
                c.line(cx+dx*arc,cy+dy*arc,cx+(float)Math.sin(b)*arc,cy-(float)Math.cos(b)*arc,
                        active?4:1,active?DARK[selected]:0x66ffffff);
                if(i%36==18)c.line(cx+dx*inner,cy+dy*inner,cx+dx*r,cy+dy*r,1,0x88ffffff);
            }
        } else c.image("glyph-"+ART[selected],cx-r/3,cy-r/3,2*r/3,2*r/3,LIGHT[selected]);
        int color=(light?LIGHT:DARK)[selected];
        int width=Math.min(91,radial?full*69/100:r*61/100), height=Math.min(44,full/3);
        for(int i=0;i<4;i++) {
            float size=radial?FieldMotion.layer(wheelPhase,1.34f+.51f*i):1;
            int w=Math.round(width*size),h=Math.round(height*size);
            if(w<18||h<12)continue;
            int idx=i,x=cx+DX[i]*(radial?r*66/100:r-w/2)-w/2,y=cy+DY[i]*(radial?r*66/100:r-h/2)-h/2;
            if(radial) {
                double arc=-.52*(1-size),reach=r*(.42+.24*size);
                double cos=Math.cos(arc),sin=Math.sin(arc);
                x=cx+(int)Math.round((DX[i]*cos-DY[i]*sin)*reach)-w/2;
                y=cy+(int)Math.round((DX[i]*sin+DY[i]*cos)*reach)-h/2;
            }
            if(moved&&over(x,y,w,h))select(i);
            boolean on=selected==i;
            int fg=light?(on?WHITE:INK):(on?INK:WHITE);
            hit(x,y,w,h,()->open(idx));
            if(on||radial)c.box(x,y,w,h,on?color:0xee09130f);
            if(on) {
                if(radial)c.dot(cx+(int)(Math.sin(angle*Math.PI/2)*r*.9),cy-(int)(Math.cos(angle*Math.PI/2)*r*.9),5,SUN);
                else c.dot(x+w-7,y+6,3,SUN);
            }
            c.center(radial?two(i+1):"↑→↓←".substring(i,i+1),x,y,w,h/2,12*size,fg,false);
            c.center(names[i],x,y+h/2-2,w,h/2,12*size,fg,on);
        }
    }

    private void cover(FieldCanvas c,float phase) {
        int w=c.right-c.left;
        boolean stack=w<520;
        int iw=stack?Math.min(w,c.h-235):Math.min(w*53/100,c.h-65);
        int ix=stack?(c.w-iw)/2:c.right-iw;
        int iy=stack?46:(c.h-iw*14/15)/2;
        int ww=stack?Math.min(330,w):w*45/100;
        int y=stack?iy+iw*14/15+22:(c.h-ww*292/1254)/2-14;
        int ih=iw*14/15;
        c.part(Part.ART);
        c.layer("aperture-0",ix,iy,iw,ih,FieldMotion.layer(phase,.64f),0,-.367f,1);
        c.layer("aperture-1",ix,iy,iw,ih,FieldMotion.layer(phase,1f),10,0,1);
        c.layer("aperture-2",ix,iy,iw,ih,FieldMotion.layer(phase,1.48f),iw/9f,0,1);
        c.layer("aperture-3",ix,iy,iw,ih,FieldMotion.layer(phase,1.86f),0,-.855f,1);
        c.layer("aperture-4",ix,iy,iw,ih,FieldMotion.layer(phase,2.37f),iw/9f,0,1);
        c.layer("aperture-5",ix,iy,iw,ih,FieldMotion.layer(phase,3.1f),10,0,1);
        c.part(Part.HEADER);
        c.brand("S A N D B O X",c.left,21,true);
        c.bold("01    /    "+tr("世界快照","WORLD SNAPSHOT"),c.left+5,y-22,11,LEAF,ww);
        c.layer("wordmark",c.left,y,ww,ww*292/1254,FieldMotion.layer(phase,1.28f),6,0,1);
        c.part(Part.CONTROLS);
        int by=y+ww*292/1254+16+Math.round(7*(1-FieldMotion.layer(phase,2.9f)));
        boolean hot=title && hit(0,0,c.w,c.h,()->open(selected));
        c.box(c.left+4,by,23,23,hot?LEAF:INK);
        c.center("↗",c.left+4,by,23,23,17,WHITE,true);
        c.bold(tr("打开沙盒工具","Open sandbox tools")+"    [Enter]",c.left+36,by+5,13,INK,ww-36);
        c.part(Part.FOOT);
        c.label("O L E L A N D    /    FIELD CUT    /    04",c.left,c.h-30,9,LEAF,w);
    }
}
