package io.github.kelemiao.oleland.ui;

import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.sandbox.SignalRecorder;
import io.github.kelemiao.oleland.sandbox.SignalRecorder.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import java.util.List;
import static io.github.kelemiao.oleland.ui.FieldCanvas.*;
import static org.lwjgl.glfw.GLFW.*;

public final class SignalScreen extends FieldScreen {
    enum View { TRACE, PROBE, ALONG, EVENTS, TIMING, DIAL, COMPARE, BREAK, TNT, HOPPER, ROUTE }
    private final SandboxSession session=SandboxSession.current();
    private final BlockPos target;
    private final PageTrack<View> pages=new PageTrack<>();
    private View view=View.TRACE;
    private State state;
    private int lane, slot, cursor=-1, gt, event=-1, choice;
    private boolean dragging;
    private int dragX,dragWidth,dragGT,dragSpan;
    private final String[] choices={tr("不设断点","Off"),tr("首次偏离参考","Differs from A"),
            tr("输出下降","Falling edge"),tr("输出上升","Rising edge"),tr("信号变化","Either edge"),
            tr("活塞开始伸出","Piston extends"),tr("TNT 源方块变化","TNT block changes")};

    public SignalScreen(Screen parent) {
        super(parent,tr("红石调试","Signal trace"));
        target=aim(Minecraft.getInstance());
        if(session!=null) {
            state=session.signals.read();
            action(Action.WATCH);
        }
    }
    private static BlockPos aim(Minecraft mc) {
        return mc.hitResult instanceof BlockHitResult hit && hit.getType()==HitResult.Type.BLOCK?hit.getBlockPos().immutable():null;
    }
    public static void bindTarget(Minecraft mc) {
        var session=SandboxSession.current();
        var pos=aim(mc);
        if(mc.player==null)return;
        if(session==null||SandboxManager.state()!=SandboxManager.State.ACTIVE||pos==null){
            mc.player.displayClientMessage(Component.literal(tr("请在沙盒内瞄准方块","Aim at a block inside the sandbox")),true);
            return;
        }
        var positions=session.signals.read().positions();
        int i=0;
        if(positions.containsValue(pos)) {
            while(!pos.equals(positions.get(i)))i++;
        } else while(i<4 && positions.containsKey(i)) i++;
        if(i<4)SignalRecorder.request(session,Action.BIND,i,pos,Stop.OFF);
        String msg=i==4?tr("探针已满，请在调试面板更换","All probes in use. Replace one in Signals."):
                two(i+1)+"   "+(positions.containsValue(pos)?tr("已移除","Removed"):tr("取样","Probe"))+"   "+pos.toShortString();
        mc.player.displayClientMessage(Component.literal(msg),true);
    }
    private void action(Action action) {
        if(action==Action.BIND && target==null)return;
        if(action!=Action.RATE && action!=Action.WATCH) { cursor=-1;event=-1; }
        SignalRecorder.request(session,action,lane,target,Stop.values()[choice]);
    }
    @Override protected boolean reserveNotifications() { return true; }
    private void change(View next) {
        view=next;
        if(next==View.BREAK)choice=state.stop().ordinal();
        if(next==View.EVENTS)event=state.events().size()-1;
        dragging=false;
        refresh();
    }
    private void focus(int index) {
        lane=Math.floorMod(index,4);
        slot=0;
    }
    private void channelOffset(int direction) {
        if(view==View.HOPPER || view==View.ROUTE)focus(lane+direction);
    }
    private void seek(int n) {
        cursor=Math.clamp(n,state.first(),state.last());
        gt=cursor;
    }
    private void difference() {
        int n=state.difference(lane);
        if(n>=0)seek(n);
    }
    private void navigate(int d) {
        if(view==View.HOPPER)slot=Math.floorMod(slot+d,5);
        else if(view==View.BREAK)choice=Math.floorMod(choice+d,choices.length);
        else if(view==View.EVENTS && !state.events().isEmpty()) {
            event=Math.floorMod(event+d,state.events().size());
            var e=state.events().get(event);
            focus(e.lane());
            seek(e.gt());
        } else seek(gt+d);
    }
    @Override protected boolean wheel(int d) { navigate(d);return true; }
    @Override public void onClose() {
        if(view!=View.TRACE)change(View.TRACE); else super.onClose();
    }
    @Override protected boolean key(int k) {
        switch(k) {
            case GLFW_KEY_SPACE -> action(Action.PLAY);
            case GLFW_KEY_PERIOD -> action(Action.ONE);
            case GLFW_KEY_J -> action(Action.TEN);
            case GLFW_KEY_K -> action(Action.HUNDRED);
            case GLFW_KEY_RIGHT -> navigate(1);
            case GLFW_KEY_LEFT -> navigate(-1);
            case GLFW_KEY_UP,GLFW_KEY_DOWN -> {
                int d=k==GLFW_KEY_UP?-1:1;
                if(view==View.BREAK || view==View.EVENTS)navigate(d);else focus(lane+d);
            }
            case GLFW_KEY_1,GLFW_KEY_2,GLFW_KEY_3,GLFW_KEY_4 -> focus(k-GLFW_KEY_1);
            case GLFW_KEY_HOME -> seek(state.first());
            case GLFW_KEY_END -> cursor=-1;
            case GLFW_KEY_P -> action(Action.BIND);
            case GLFW_KEY_DELETE -> action(Action.DROP);
            case GLFW_KEY_A -> action(Action.BASELINE);
            case GLFW_KEY_R -> action(Action.RESET);
            case GLFW_KEY_Q -> channelOffset(-1);
            case GLFW_KEY_E -> {if(view==View.HOPPER || view==View.ROUTE)channelOffset(1);else difference();}
            case GLFW_KEY_B -> change(View.BREAK);
            case GLFW_KEY_C -> change(View.COMPARE);
            case GLFW_KEY_D -> change(View.DIAL);
            case GLFW_KEY_T -> change(View.TNT);
            case GLFW_KEY_H -> change(View.HOPPER);
            case GLFW_KEY_L -> change(View.EVENTS);
            case GLFW_KEY_V -> change(switch(view) {
                case TRACE -> View.PROBE;
                case PROBE -> View.ALONG;
                case EVENTS,DIAL -> View.TIMING;
                case TIMING -> View.EVENTS;
                case HOPPER -> View.ROUTE;
                case ROUTE -> View.HOPPER;
                default -> View.TRACE;
            });
            case GLFW_KEY_ENTER -> {
                if(view==View.BREAK)arm();
                else if(view==View.TRACE)action(Action.BIND);
                else change(View.TRACE);
            }
            default -> {return false;}
        }
        return true;
    }

    private void arm() {
        if(choice!=0 && (!state.positions().containsKey(lane) || state.waiting() || choice==1&&state.reference().isEmpty()))return;
        action(Action.ARM);
        change(View.TRACE);
    }

    private static String value(Frame f,int lane) {
        return f==null||!f.at(lane).known()?"—":Integer.toString(f.at(lane).power());
    }
    private String block(int i) {
        Frame frame=state.at(gt);
        if(!state.positions().containsKey(i))return tr("未取样","Empty");
        return frame==null||!frame.at(i).known()?tr("等待数据","Waiting"):frame.at(i).block().getName().getString();
    }
    private String coords(int i) { var p=state.positions().get(i); return p==null?"—":p.toShortString(); }
    private int start(int span) {
        // Keep the time axis under the cursor fixed for the entire drag.
        if(dragging && dragSpan==span)return dragGT;
        return Math.max(state.first(),Math.min(gt-span/2,state.last()-span+1));
    }

    @Override protected void draw(FieldCanvas c) {
        if(session==null||session!=SandboxSession.current())return;
        state=session.signals.read();
        gt=cursor<0?state.last():Math.clamp(cursor,state.first(),state.last());
        pages.draw(c,view,current->paintView(c,current));
    }

    private void paintView(FieldCanvas c,View view) {
        switch(view){
            case TRACE,PROBE,ALONG -> live(c,view);
            case EVENTS,TIMING,DIAL,COMPARE -> analysis(c,view);
            case BREAK -> breakpoint(c);
            case TNT -> tnt(c);
            case HOPPER,ROUTE -> hoppers(c,view);
        }
    }

    private void toolbar(FieldCanvas c) {
        int w=c.right-c.left,sw=w/9;
        boolean split=w<480;
        if(split)sw=w/5;
        int x=c.left,y=15;
        String[] buttons={"GT "+gt,state.frozen()?tr("▶ 继续","▶ Run"):tr("Ⅱ 暂停","Ⅱ Pause"),
                tr("+1 刻","+1 GT"),tr("+10 刻","+10 GT"),tr("+100 刻","+100 GT"),tr("复位记录","Reset"),state.speed()+" GT/s",
                tr("◆ 断点","◆ Stop"),tr("存为参考 A","Save A")};
        Runnable[] actions={()->cursor=-1,()->action(Action.PLAY),()->action(Action.ONE),()->action(Action.TEN),
                ()->action(Action.HUNDRED),()->action(Action.RESET),()->action(Action.RATE),()->change(View.BREAK),()->action(Action.BASELINE)};
        for(int i=0;i<buttons.length;i++) {
            if(i==5 && split){ x=c.left;y+=29;sw=w/4; }
            int bg=i==0?PAPER:i==1?MINT:i==7&&state.stop()!=Stop.OFF?RED:PANEL;
            button(c,buttons[i],x,y,sw-1,28,bg,bg==PANEL?WHITE:INK,actions[i]);
            x+=sw;
        }
        String status=state.waiting()?tr("等待 Servux，暂不可步进","Waiting for sync"):
                state.stopped()>=0?tr("命中断点  ","Stopped  ")+state.stopped()+" GT":
                state.frozen()?tr("已暂停","Paused"):tr("运行中","Running");
        String label=status+"    /    "+(cursor<0?"LIVE":"REPLAY")+"    /    "+state.history().size()+" GT";
        c.box(c.left,y+32,Math.min(230,w),20,PANEL);
        c.label(label,c.left+7,y+37,10,state.waiting()?WARN:WHITE,Math.min(214,w-10));
    }

    private void live(FieldCanvas c,View view) {
        c.part(Part.GROUND);
        c.box(0,0,c.w,c.h,0x2806110f);
        c.part(Part.HEADER);
        toolbar(c);
        int w=c.right-c.left, h=Math.clamp(c.h*39/100,177,250), top=c.h-h;
        if(w<480) { h+=31;top-=31; }
        c.part(Part.CONTROLS);
        int row=Math.min(150,w/4);
        for(int i=0;i<4;i++) {
            int idx=i,x=(c.w-4*row)/2+row*i,y=w<480?104:74;
            int col=SIGNAL[i],fg=i==lane?INK:WHITE;
            int height=view==View.ALONG?57:23;
            c.part(Part.WORLD);marker(c,i,x+row/2,y+height);c.part(Part.CONTROLS);
            if(hit(x,y,row-3,height,()->focus(idx)))c.border(x-1,y-1,row-1,height+2,WHITE);
            c.box(x,y,row-3,height,i==lane?col:PANEL);
            c.box(x,y,2,height,col);
            c.bold(two(i+1)+"   "+block(i),x+6,y+6,11,fg,row-35);
            c.end(value(state.at(gt),i),x+row-8,y+6,11,fg,21);
            if(view==View.ALONG)plot(c,i,x+6,y+27,row-15,23,32,fg,false);
        }
        c.part(Part.BODY);
        if(view==View.PROBE) {
            var p=state.positions().get(lane);
            int box=Math.min(244,w), y=Math.max(w<480?135:102,c.h/2-77);
            c.box(c.left,y,box,170,PAPER);
            c.box(c.left,y,box,4,SIGNAL[lane]);
            c.bold("PROBE    /    "+two(lane+1)+"          GT "+gt,c.left+13,y+15,10,LEAF,box-26);
            c.bold(block(lane),c.left+13,y+35,22,INK,box-71);
            c.end(value(state.at(gt),lane),c.left+box-12,y+32,26,LEAF,46);
            c.label(coords(lane),c.left+13,y+64,11,INK,box-26);
            plot(c,lane,c.left+13,y+87,box-26,31,36,LEAF,false);
            button(c,tr("定位差异","Difference"),c.left+12,y+133,box/2-16,26,INK,WHITE,this::difference);
            button(c,tr("沿线观察","All probes"),c.left+box/2+2,y+133,box/2-14,26,LEAF,WHITE,()->change(View.ALONG));
            if(p!=null){c.part(Part.WORLD);WorldGuide.outline(c,p,WARN);}
        }
        if(view!=View.TRACE) {
            c.part(Part.FOOT);
            c.box(0,c.h-43,c.w,43,PANEL);
            footer(c,tr("波形   ↑↓ 探针   ←→ 逐刻   V 视图   B 断点   C 对照","Trace    ↑↓ Probe    ←→ Tick    V View    B Stop    C Compare"),false);
            return;
        }
        c.part(Part.BODY);
        c.box(0,top,c.w,h,0xfa091713);
        c.box(0,top,c.w,1,MINT);
        int x=c.left,y=top+7;
        boolean split=w<480;
        int a=split?w:w/3;
        c.bold(tr("逐刻记录","Trace")+"   /   "+two(lane+1)+"   "+coords(lane),x,y+4,13,SIGNAL[lane],a-5);
        View[] views={View.PROBE,View.EVENTS,View.TIMING,View.DIAL,View.COMPARE,View.TNT,View.HOPPER};
        String[] titles={tr("探针","Probe"),tr("事件","Edges"),tr("时序","Timing"),tr("表盘","Dial"),tr("对照","A / B"),"TNT",tr("漏斗","Items")};
        if(split)y+=27;
        int sw=(split?w:w-a)/views.length;
        for(int i=0;i<views.length;i++) {
            View next=views[i];
            button(c,titles[i],c.right-(views.length-i)*sw,y,sw-1,22,0xff1a2b24,WHITE,()->change(next));
        }
        y+=28;
        int rowH=(c.h-y-58)/4, label=Math.min(123,w/4);
        int plotX=x+label, plotW=w-label-32;
        for(int i=0;i<4;i++) {
            int idx=i,ry=y+i*rowH;
            c.box(x,ry,w,rowH-2,i==lane?0x2525efbc:0x0dffffff);
            c.box(x,ry,4,rowH-2,SIGNAL[i]);
            c.label(two(i+1)+"   "+block(i),x+10,ry+rowH/2-6,11,WHITE,label-14);
            hit(x,ry,label,rowH,()->focus(idx));
            plot(c,i,plotX,ry+4,plotW,rowH-9,48,SIGNAL[i],true);
            c.end(value(state.at(gt),i),c.right-4,ry+rowH/2-6,12,SIGNAL[i],26);
        }
        timeline(plotX,y,plotW,rowH*4,48);
        if(state.positions().isEmpty()) {
            String msg=tr("瞄准方块按 P 取样，或绑定「红石探针」快捷键","Aim at a block and press P or bind the probe key");
            c.box(plotX,y+rowH,plotW,rowH*2,PANEL);
            c.center(msg,plotX+3,y+rowH,plotW-6,rowH*2,13,MINT,true);
        }
        c.part(Part.FOOT);
        y=c.h-50;
        int bw=Math.min(100,w/4);
        button(c,tr("[P] 取样","[P] Bind"),x,y,bw,21,target==null?PANEL:MINT,target==null?MUTED:INK,()->action(Action.BIND));
        button(c,tr("移除","Remove"),x+bw+3,y,bw,21,PANEL,WHITE,()->action(Action.DROP));
        button(c,tr("[E] 首次偏差","[E] First diff"),x+2*bw+6,y,bw,21,PANEL,WARN,this::difference);
        button(c,tr("[End] 实时","[End] Live"),x+3*bw+9,y,bw-9,21,PANEL,MINT,()->cursor=-1);
        c.label(tr("Esc 返回    空格 播放/暂停    ←→ 逐刻    ↑↓ 探针    V 收起    B 断点    A 存参考后重录",
                "Esc Back    Space Play / Pause    ←→ Tick    ↑↓ Probe    V Collapse    B Stop    A Save & restart"),x,c.h-21,10,MUTED,w);
        hit(x,c.h-25,50,22,this::onClose);
    }

    private void marker(FieldCanvas c,int i,int x,int y) {
        var pos=state.positions().get(i);
        if(pos==null || !WorldGuide.visible(c,pos))return;
        var v=minecraft.gameRenderer.projectPointToScreen(pos.getCenter());
        int u=(int)((v.x+1)*c.w/2), t=Math.round(c.projectY(v.y));
        if(t<0)return;
        c.line(x,y,u,t,1,0x99ffffff);
        c.dot(u,t,4,INK); c.dot(u,t,3,SIGNAL[i]);
    }

    private void timeline(int x,int y,int width,int height,int span) {
        int first=start(span);
        hit(x,y,width,height,()->{
            dragX=x;dragWidth=width;dragGT=first;dragSpan=span;
            dragging=true;
            drag(mx,my);
        });
    }
    @Override protected boolean drag(int x,int y) {
        if(!dragging)return false;
        if(view==View.DIAL) {
            double angle=Math.atan2(x-dragX,dragWidth-y);
            seek(dragGT+Math.floorMod((int)Math.round(angle*dragSpan/(Math.PI*2)),dragSpan));
        } else seek(dragGT+Math.round((x-dragX)*(dragSpan-1f)/dragWidth));
        return true;
    }
    @Override protected void release() { dragging=false; }

    /** Draw a staircase at the native GT boundaries. Missing samples are gaps, not level zero. */
    private void plot(FieldCanvas c,int idx,int x,int y,int w,int h,int span,int col,boolean baseline) {
        int first=start(span);
        c.box(x,y+h,w,1,LINE);
        float dx=w/(span-1f);
        for(int layer=baseline&&!state.reference().isEmpty()?1:0;layer>=0;layer--){
            int old=-1,stroke=layer==0?col:0xff8d9e9b;
            for(int i=0;i<span;i++){
                int n=i+first;
                var frame=layer==0?state.at(n):state.baseline(n);
                int level=frame==null?-1:frame.at(idx).power();
                if(level>=0) {
                    int u=x+Math.round(i*dx),v=y+h-level*h/15;
                    if(old>=0 && old!=v)c.box(u,Math.min(old,v),1,Math.abs(old-v)+1,stroke);
                    int step=Math.round((i+1)*dx)-Math.round(i*dx);
                    int end=layer==0?state.last():state.reference().getLast().gt();
                    if(i<span-1 && n<end)c.box(u,v,Math.max(1,step-(layer==1?3:0)),layer==1?1:2,stroke);
                    if(layer==0 && n==gt) {
                        c.box(u,y-3,1,h+7,0x998d9e9b);
                        c.dot(u,v,2,col);
                    }
                    old=v;
                } else old=-1;
            }
        }
    }
    private void analysis(FieldCanvas c,View view) {
        boolean dark=view==View.EVENTS;
        int ink=dark?WHITE:INK, accent=dark?SIGNAL[lane]:LEAF;
        c.part(Part.GROUND);
        c.box(0,0,c.w,c.h,dark?NIGHT:PAPER);
        c.part(Part.GRID);
        c.grid(!dark);
        int x=c.left,w=c.right-x;
        c.part(Part.HEADER);
        c.brand("T R A C E    /    "+view,x,18,!dark);
        String title=switch(view) {
            case EVENTS -> tr("事件记录","Events");
            case TIMING -> tr("时序对照","Timing");
            case COMPARE -> tr("同刻对照","Compare");
            default -> tr("逐刻回放","Replay");
        };
        c.bold(title,x,50,29,ink,w/2);
        c.end("GT   "+gt,c.right,41,35,accent,w/2);
        c.part(Part.BODY);
        int top=104, bot=c.h-103, h=bot-top;
        String detail=block(lane)+"     /     "+coords(lane);
        switch(view) {
            case DIAL -> dial(c,x,top,w,h);
            case COMPARE -> {
                int diff=state.difference(lane);
                for(int i=0;i<2;i++) {
                    int side=w/2-3,sx=x+i*(side+6),col=i==0?INK:BLUE;
                    c.box(sx,top,side,25,col);
                    c.bold(i==0?tr("A   参考记录","A   Reference"):tr("B   实验记录","B   Current"),sx+9,top+6,12,WHITE,side-18);
                    c.box(sx,top+25,side,h/2-21,0xfffafbf7);
                    Frame sample=i==0?state.baseline(gt):state.at(gt);
                    String name=sample==null||!sample.at(lane).known()?"—":sample.at(lane).block().getName().getString();
                    c.label(name,sx+9,top+37,17,col,side-77);
                    c.end(value(sample,lane),sx+side-9,top+32,27,col,56);
                    if(h>=190 && sample!=null) {
                        int py=top+63;
                        for(int n=0;n<4;n++) {
                            var point=sample.at(n);
                            int bw=(side-20)/4,bx=sx+10+n*bw,hh=h/2-64;
                            if(point.known() && hh>=25) {
                                c.box(bx,py,bw-2,hh,0x0e091713);
                                float size=Math.min(84,Math.min(bw-12,hh-9));
                                c.item(point.block().asItem().getDefaultInstance(),bx+(bw-2-size)/2,py+(hh-3-size)/2,size);
                                c.bold(two(n+1),bx+4,py+3,9,col,bw-10);
                                c.box(bx,py+hh-3,(bw-2)*point.power()/15,3,SIGNAL[n]);
                                if(n==lane)c.border(bx,py,bw-2,hh,col);
                                int idx=n;
                                hit(bx,py,bw-2,hh,()->focus(idx));
                            }
                        }
                    }
                }
                c.box(x,top+h/2+9,w,h/2-8,WHITE);
                for(int i=0;i<48;i+=4)c.box(x+10+Math.round(i*(w-20)/47f),top+h/2+17,1,h/2-28,0x12091713);
                plot(c,lane,x+10,top+h/2+18,w-20,h/2-29,48,BLUE,true);
                timeline(x+10,top+h/2+9,w-20,h/2-9,48);
                detail=state.reference().isEmpty()?tr("按 A 将当前波形存为参考，并从 0 重新取样。","Press A to keep this trace as reference and restart."):
                        diff<0?tr("共同采样区间未发现差异","No difference in shared samples"):tr("[E] 首次偏离   GT ","[E] First difference  GT ")+diff;
            }
            case EVENTS,TIMING -> {
                int rh=h/4,nw=Math.min(w/4,130);
                for(int i=0;i<4;i++){
                    int idx=i,y=top+rh*i;
                    int col=dark?SIGNAL[i]:i==lane?LEAF:GREY;
                    c.bold(two(i+1)+"    "+block(i),x,y+rh/2-7,13,col,nw-4);
                    hit(x,y,nw,rh,()->focus(idx));
                    if(dark)plot(c,i,x+nw,y+6,w-nw-26,rh-15,32,col,true);
                    else {
                        int sx=x+nw,sw=w-nw-22;
                        c.box(sx,y+rh/2,sw,1,LINE);
                        for(var e:state.events())if(e.lane()==i&&e.gt()>=start(32)&&e.gt()<start(32)+32){
                            int xx=sx+Math.round((e.gt()-start(32))*sw/31f);
                            c.dot(xx,y+rh/2,4,e.gt()==gt?SUN:col);
                            if(i==lane||e.gt()==gt)c.label(""+e.gt(),xx-7,y+rh/2-16,9,col,30);
                        }
                    }
                    c.end(value(state.at(gt),i),c.right,y+rh/2-6,12,col,24);
                }
                timeline(x+nw,top,w-nw-26,h,32);
                if(dark) {
                    if(state.events().isEmpty())detail=tr("暂无信号变化","No edges recorded");
                    else {
                        int idx=event<0?state.events().size()-1:Math.min(event,state.events().size()-1);
                        var e=state.events().get(idx);
                        detail=(idx+1)+" / "+state.events().size()+"    GT "+e.gt()+"    "+two(e.lane()+1)+"    "+e.before()+" → "+e.after();
                    }
                } else {
                    int origin=-1,at=-1;
                    for(Edge e:state.events())if(e.gt()>=start(32)&&e.gt()<start(32)+32) {
                        if(origin<0)origin=e.gt();
                        if(e.lane()==lane){at=e.gt();break;}
                    }
                    if(at>=0)detail=block(lane)+"     GT "+at+"    /    "+tr("距首个边沿 +","From first edge +")+(at-origin)+" GT";
                }
            }
            default -> {}
        }
        c.part(Part.CONTROLS);
        c.box(x,bot+9,w,1,LINE);
        c.label(detail,x,bot+23,13,ink,w-117);
        button(c,tr("定位到波形","Inspect"),c.right-110,bot+14,110,35,accent,dark?INK:WHITE,()->change(View.TRACE));
        footer(c,dark?tr("波形    ←→ 前后事件     V 时序图","Trace    ←→ Event    V Timing"):
                tr("波形    ←→ 逐刻    ↑↓ 探针    E 首次偏差    End 实时","Trace    ←→ Tick    ↑↓ Probe    E Difference    End Live"),!dark);
    }

    private void dial(FieldCanvas c,int x,int y,int w,int h) {
        int r=Math.min(w/3,h/2),cx=x+w/3,cy=y+h/2,span=48,start=start(span);
        c.dot(cx,cy,r,WHITE);
        c.dot(cx,cy,r/4,INK);
        c.center(""+gt,cx-r/4,cy-r/4,r/2,r/2,20,WHITE,true);
        for(int i=0;i<span;i++) {
            double a=Math.PI*2*i/span;
            float dx=(float)Math.sin(a),dy=-(float)Math.cos(a);
            c.line(cx+dx*(r-4),cy+dy*(r-4),cx+dx*(r-9),cy+dy*(r-9),1,INK);
            if(i+start==gt) {
                c.line(cx+dx*(r/4),cy+dy*(r/4),cx+dx*(r-6),cy+dy*(r-6),2,LEAF);
                c.dot(cx+Math.round(dx*(r-6)),cy+Math.round(dy*(r-6)),4,SUN);
            }
            var f=state.at(start+i);
            var ref=state.baseline(start+i);
            if(f!=null)for(int j=0;j<4;j++) {
                int u=r*(35+13*j)/100;
                boolean diff=ref!=null && ref.at(j).known() && f.at(j).known() && f.at(j).power()!=ref.at(j).power();
                c.dot(cx+Math.round(dx*u),cy+Math.round(dy*u),Math.max(1,r/30),diff?SIGNAL[j]:LINE);
            }
        }
        hit(cx-r,cy-r,2*r,2*r,()->{
            dragX=cx;dragWidth=cy;dragGT=start;dragSpan=span;dragging=true;drag(mx,my);
        });
        for(int i=0;i<4;i++) {
            int idx=i,sy=y+h*i/5,bx=cx+r+10,bw=x+w-bx;
            button(c,block(i)+"   "+value(state.at(gt),i),bx,sy,bw,h/5-2,i==lane?INK:WHITE,i==lane?WHITE:INK,()->focus(idx));
            c.box(bx,sy,3,h/5-2,SIGNAL[i]);
        }
        c.wrap(tr("拖动表盘，色段显示与 A 的差异。","Drag to seek. Color marks differences from A."),cx+r+10,y+h*4/5+2,x+w-cx-r-10,10,3,GREY);
    }

    private void breakpoint(FieldCanvas c) {
        int w=Math.min(314,c.w-36),x=18,h=Math.min(38,(c.h-192)/choices.length);
        c.part(Part.GROUND);
        c.box(0,0,w,c.h,PAPER);
        c.part(Part.HEADER);
        c.bold("///    B R E A K P O I N T      /      "+two(lane+1),x,17,9,LEAF,w-36);
        c.bold(tr("断点条件","Breakpoint"),x,39,26,INK,w-36);
        c.label(block(lane)+"    /    "+coords(lane),x,77,12,INK,w-36);
        c.part(Part.CONTROLS);
        for(int i=0;i<choices.length;i++) {
            int n=i;
            button(c,two(i+1)+"     "+choices[i],x,100+i*h,w-36,h-1,choice==i?WARN:0xffe0e4df,INK,()->choice=n);
        }
        String note=state.waiting()?tr("等待区块接管","Waiting for sync"):!state.positions().containsKey(lane)?
                tr("请先取样","Bind a probe first"):choice==1&&state.reference().isEmpty()?tr("请先保存参考 A","Save A first"):
                tr("命中时暂停本地沙盒模拟","Pauses local simulation on hit");
        c.label(note,x,105+choices.length*h,11,GREY,w-36);
        primary(c,choice==0?tr("取消断点","Disarm"):tr("运行至断点","Run until hit"),"ENTER",x,c.h-67,w-36,33,INK,WHITE,this::arm);
        c.label(tr("Esc  返回     1–4  切换探针","Esc  Back    1–4  Probe"),x,c.h-24,11,INK,w-36);
        c.part(Part.BODY);
        if(c.w>w+180) {
            c.box(w+25,65,c.w-w-52,100,PANEL);
            plot(c,lane,w+36,89,c.w-w-74,55,48,SIGNAL[lane],true);
        }
    }

    private void hoppers(FieldCanvas c,View view) {
        int w=Math.min(286,c.w-2*c.left),x=c.left,y=Math.max(22,c.h/2-138);
        boolean route=view==View.ROUTE;
        if(route) {
            int sw=(c.right-c.left)/4;
            for(int i=0;i<4;i++) {
                c.part(Part.CONTROLS,i*.035f);
                int idx=i,u=c.left+i*sw;
                var f=state.at(gt);
                var sample=f==null?null:f.at(i);
                int count=sample==null?0:sample.slots().stream().mapToInt(Slot::count).sum();
                button(c,two(i+1)+"    "+(sample==null||sample.slots().isEmpty()?"—":
                        (sample.locked()?tr("锁定","Locked"):tr("物品","Items"))+" × "+count),u,30,sw-2,45,
                        i==lane?MINT:PANEL,i==lane?INK:WHITE,()->focus(idx));
                marker(c,i,u+sw/2,75);
            }
            x=c.left;w=c.right-x;y=c.h-158;
            c.box(x,y,w,101,PAPER);
            c.bold(tr("物品数量   /   逐刻","Item count    /    GT"),x+10,y+9,13,INK,w-20);
            sw=(w-20)/10;
            for(int n=0;n<10;n++) {
                int t=start(10)+n;
                Frame f=state.at(t);
                if(f==null)continue;
                var sample=f.at(lane);
                var slots=sample.slots();
                int number=slots.stream().mapToInt(Slot::count).sum();
                int u=x+10+sw*n;
                c.center(""+t,u,y+30,sw,16,10,GREY,false);
                button(c,slots.isEmpty()?"—":""+number,u,y+49,sw-1,39,gt==t?INK:0xffdfe6dd,gt==t?MINT:INK,()->seek(t));
            }
        } else {
            c.box(x,y,w,261,PAPER);
            c.box(x,y,w,4,SIGNAL[lane]);
            c.part(Part.HEADER);
            c.bold("H O P P E R    /    "+two(lane+1)+"          GT "+gt,x+13,y+16,10,LEAF,w-26);
            c.bold(block(lane),x+13,y+37,22,INK,w-26);
            c.label(coords(lane),x+13,y+66,11,GREY,w-26);
            var p=state.positions().get(lane);
            if(p!=null)WorldGuide.outline(c,p,SIGNAL[lane]);
            var f=state.at(gt);
            var sample=f==null?null:f.at(lane);
            List<Slot> slots=sample==null?List.of():sample.slots();
            if(slots.isEmpty())c.wrap(tr("当前探针没有可读的漏斗数据。请瞄准漏斗后取样。","No hopper data. Bind a probe to a hopper."),x+13,y+109,w-26,13,3,GREY);
            else {
                int cell=(w-26)/5;
                c.part(Part.CONTROLS);
                for(int i=0;i<5;i++){
                    Slot s=slots.get(i);
                    int idx=i,u=x+13+cell*i;
                    c.box(u,y+89,cell-1,cell-1,i==slot?INK:0xff34413a);
                    hit(u,y+89,cell,cell,()->slot=idx);
                    if(i==slot)c.box(u,y+86+cell,cell-1,3,SUN);
                    if(s.count()>0) {
                        c.item(s.item().getDefaultInstance(),u+cell/2-8,y+89+cell/2-10,16);
                        c.end(""+s.count(),u+cell-4,y+76+cell,11,WHITE,cell-8);
                    }
                }
                Slot s=slots.get(slot);
                c.bold(s.count()==0?tr("空槽位","Empty"):s.item().getDefaultInstance().getHoverName().getString()+" × "+s.count(),x+13,y+154,14,INK,w-26);
                c.label((sample.locked()?tr("红石锁定","Locked"):tr("未锁定","Unlocked"))+"      /      "+tr("冷却 ","Cooldown ")+sample.cooldown()+" GT",
                        x+13,y+184,12,LEAF,w-26);
            }
            button(c,tr("[V] 沿线对照","[V] Compare"),x+13,y+216,w-26,30,INK,WHITE,()->change(View.ROUTE));
        }
        c.part(Part.FOOT);
        c.box(0,c.h-43,c.w,43,PANEL);
        footer(c,tr("波形    ↑↓ 探针    ←→ 切换    V 视图","Trace    ↑↓ Probe    ←→ Browse    V View"),false);
    }

    private void tnt(FieldCanvas c) {
        c.part(Part.GROUND);
        c.box(0,0,c.w,c.h,NIGHT);
        c.grid(false);
        int w=c.right-c.left,x=c.left,top=99;
        boolean stack=w<530;
        int h=c.h-(stack?298:166),sw=stack?w:w*63/100,label=Math.min(93,sw/4);
        c.part(Part.HEADER);
        c.brand("T N T    /    T R A C E",x,18,false);
        c.bold(tr("TNT 追踪","TNT trace"),x,51,28,WHITE,w);
        String[] labels={tr("源方块","Source"),tr("移动活塞","Piston"),tr("附近实体","Nearest"),tr("引信","Fuse")};
        c.part(Part.BODY);
        int span=24,first=start(span);
        for(int i=0;i<4;i++){
            int y=top+i*h/4+h/8;
            c.label(labels[i],x,y-6,12,SIGNAL[i],label);
            c.box(x+label,y,sw-label,1,LINE);
            for(int n=0;n<span;n++) {
                var f=state.at(first+n);
                if(f==null)continue;
                var s=f.at(lane);
                boolean active=switch(i) {
                    case 0 -> s.block()==Blocks.TNT;
                    case 1 -> s.block()==Blocks.MOVING_PISTON;
                    case 2 -> s.tnt()>=0;
                    default -> s.fuse()>=0;
                };
                int u=x+label+Math.round((sw-label)*n/(span-1f));
                if(active)c.dot(u,y,4,SIGNAL[i]);
                if(first+n==gt)c.box(u,y-h/8,1,h/4,WHITE);
            }
        }
        timeline(x+label,top,sw-label,h,span);
        int u=stack?x:x+sw+18,v=stack?top+h+10:top,pw=stack?sw:w-sw-18;
        c.part(Part.CONTROLS);
        c.box(u,v,pw,stack?129:h,PAPER);
        c.box(u,v,pw,4,SIGNAL[2]);
        c.bold("GT   "+gt,u+12,v+14,21,INK,pw-24);
        c.label(two(lane+1)+"     /     "+coords(lane),u+12,v+47,11,INK,pw-24);
        var f=state.at(gt);
        var s=f==null?null:f.at(lane);
        c.wrap(s==null||s.tnt()<0?tr("探针周围 5 格内没有检测到已点燃的 TNT。","No primed TNT within 5 blocks of probe."):
                "TNT #"+s.tnt()+"    /    "+tr("引信 ","Fuse ")+s.fuse()+" GT",u+12,v+69,pw-24,13,3,GREY);
        footer(c,tr("波形    ↑↓ 探针    ←→ 逐刻    仅显示同一时间附近的状态","Trace    ↑↓ Probe    ←→ Tick    Proximity only"),false);
    }
}
