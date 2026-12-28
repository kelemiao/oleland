package io.github.kelemiao.oleland.ui;

import io.github.kelemiao.oleland.kernel.execution.SignalTrace;
import io.github.kelemiao.oleland.kernel.execution.TickCommand;
import io.github.kelemiao.oleland.sandbox.IndependentExperiment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import java.util.List;
import static io.github.kelemiao.oleland.ui.FieldCanvas.*;
import static org.lwjgl.glfw.GLFW.*;

/** Compact Field Cut inspection panel. Every line is delivered by the actual
 * independent server's native tick recorder; browsing history does not advance it. */
public final class IndependentSignalScreen extends FieldScreen {
    private final BlockPos target;
    private int polls,cursor=-1;
    private long generation=-1;
    public IndependentSignalScreen(Screen parent){
        super(parent,tr("独立核心 · 原版信号","Independent · Native signals"));
        var hit=Minecraft.getInstance().hitResult;
        target=hit instanceof BlockHitResult block&&block.getType()==HitResult.Type.BLOCK?block.getBlockPos().immutable():null;
    }
    @Override protected boolean reserveNotifications(){return true;}
    @Override public void tick(){
        if(!IndependentExperiment.recording()){minecraft.setScreen(parent);return;}
        if(polls++%8==0)IndependentExperiment.pollSignals();
    }
    public int selectedFrame(){return cursor;}
    private void step(int n){cursor=-1;IndependentExperiment.clock(TickCommand.step(n));}
    private void toggleClock(){
        var clock=IndependentExperiment.signalClock();
        if(clock!=null&&!clock.stepping())IndependentExperiment.clock(clock.frozen()?TickCommand.RESUME:TickCommand.PAUSE);
    }
    private void bind(){
        if(target!=null)IndependentExperiment.toggleSignal(target.getX(),target.getY(),target.getZ());
    }
    private void seek(int n){
        var trace=IndependentExperiment.signalTrace();
        if(trace==null||trace.frames().isEmpty())return;
        cursor=Math.clamp(n,0,trace.frames().size()-1);
    }
    @Override protected boolean key(int code){
        switch(code){
            case GLFW_KEY_SPACE -> toggleClock();
            case GLFW_KEY_PERIOD -> step(1);
            case GLFW_KEY_J -> step(10);
            case GLFW_KEY_K -> step(100);
            case GLFW_KEY_P -> bind();
            case GLFW_KEY_R -> IndependentExperiment.clearSignals();
            case GLFW_KEY_LEFT,GLFW_KEY_RIGHT -> {
                var trace=IndependentExperiment.signalTrace();
                if(trace!=null)seek((cursor<0?trace.frames().size()-1:cursor)+(code==GLFW_KEY_LEFT?-1:1));
            }
            case GLFW_KEY_END -> cursor=-1;
            default -> {return false;}
        }
        return true;
    }
    @Override protected void draw(FieldCanvas c){
        if(!IndependentExperiment.recording())return;
        var trace=IndependentExperiment.signalTrace();
        var clock=IndependentExperiment.signalClock();
        List<SignalTrace.Frame> frames=trace==null?List.of():trace.frames();
        List<SignalTrace.Point> points=trace==null?List.of():trace.points();
        if(trace!=null&&generation!=trace.generation()){generation=trace.generation();cursor=-1;}
        if(cursor>=frames.size())cursor=-1;
        var selected=frames.isEmpty()?null:frames.get(cursor<0?frames.size()-1:cursor);
        // Keep the main view, lower action bar and left-side chat outside the
        // panel as far as the current viewport permits. Toast inset is already
        // reserved by FieldScreen. An opaque inspection plate avoids ghosted text.
        int width=Math.min(c.right-c.left,Math.max(360,c.w*45/100));
        int height=Math.min(c.h-38,Math.max(240,c.h*56/100));
        int x=c.right-width,y=12;
        c.part(FieldCanvas.Part.GROUND);
        c.box(x,y,width,height,NIGHT);
        c.border(x,y,width,height,LINE);
        c.part(FieldCanvas.Part.HEADER);
        c.box(x,y,3,41,MINT);
        c.bold(tr("独立原版 · 信号","INDEPENDENT / SIGNALS"),x+11,y+8,17,WHITE,width-23);
        String clockLabel=clock==null?tr("等待时钟","Awaiting clock"):clock.stepping()?tr("原版步进中","Stepping"):
                clock.frozen()?tr("模拟已暂停","Simulation paused"):tr("模拟运行中","Simulation running");
        String state=clockLabel+"   /   "+(selected==null?tr("未采集","No samples"):"GT "+selected.gameTime())+"   "+(cursor<0?"LIVE":"HISTORY");
        c.label(state,x+11,y+29,10,clock==null?WARN:MINT,width-23);
        c.part(FieldCanvas.Part.BODY);
        int px=x+12,py=y+49,pw=width-24,ph=height-103;
        int n=Math.max(1,points.size()),row=Math.max(22,ph/n);
        if(frames.isEmpty())c.label(tr("瞄准元件打开面板；P 绑定，或使用坐标命令。","Aim before opening; P binds, or use a coordinate command."),
                px,py+8,12,MUTED,pw);
        else{
            int graphX=px+Math.min(130,pw/3),graphW=Math.max(12,px+pw-graphX-4);
            long first=frames.getFirst().gameTime(),last=frames.getLast().gameTime();
            long span=Math.max(1,last-first);
            for(int i=0;i<points.size();i++){
                var point=points.get(i);var sample=selected.samples().get(i);
                int top=py+i*row,graphTop=top+3,graphBottom=top+row-6;
                c.box(px,top,3,row-3,SIGNAL[i]);
                c.bold(two(i+1)+"  "+point.x()+" "+point.y()+" "+point.z(),px+7,top+2,11,WHITE,graphX-px-12);
                String value=!sample.loaded()?tr("未加载","Unloaded"):!sample.known()?tr("未知","Unknown"):String.valueOf(sample.power());
                c.label(value+"  "+sample.block(),px+7,top+15,9,sample.known()?SIGNAL[i]:WARN,graphX-px-12);
                c.line(graphX,graphTop,graphX+graphW,graphTop,1,LINE);
                c.line(graphX,graphBottom,graphX+graphW,graphBottom,1,LINE);
                SignalTrace.Frame before=null;
                for(var frame:frames){
                    var a=frame.samples().get(i);
                    float xx=graphX+graphW*(frame.gameTime()-first)/(float)span;
                    if(!a.known()){c.box((int)xx,graphTop,2,3,WARN);before=null;continue;}
                    float yy=graphBottom-(graphBottom-graphTop)*a.power()/15f;
                    if(before!=null&&frame.gameTime()==before.gameTime()+1){
                        float bx=graphX+graphW*(before.gameTime()-first)/(float)span;
                        float by=graphBottom-(graphBottom-graphTop)*before.samples().get(i).power()/15f;
                        c.line(bx,by,xx,by,1.4f,SIGNAL[i]);c.line(xx,by,xx,yy,1.4f,SIGNAL[i]);
                    }else c.dot((int)xx,(int)yy,1,SIGNAL[i]);
                    before=frame;
                }
            }
            float cursorX=graphX+graphW*(selected.gameTime()-first)/(float)span;
            c.line(cursorX,py,cursorX,py+row*points.size()-4,1.2f,WHITE);
            hit(graphX,py,graphW,row*points.size(),()->{
                long sought=first+Math.round(span*Math.clamp((mx-graphX)/(float)graphW,0f,1f));
                int closest=0;for(int j=1;j<frames.size();j++)
                    if(Math.abs(frames.get(j).gameTime()-sought)<Math.abs(frames.get(closest).gameTime()-sought))closest=j;
                seek(closest);
            });
            c.label("GT "+first+" – "+last+"   /   "+frames.size()+" "+tr("实测帧","native frames"),px,y+height-55,9,MUTED,pw);
        }
        c.part(FieldCanvas.Part.CONTROLS);
        String[] names={clock!=null&&clock.frozen()?tr("继续","Run"):tr("暂停","Pause"),"+1","+10","+100",tr("P 绑定","P Bind"),"LIVE"};
        Runnable[] actions={this::toggleClock,()->step(1),()->step(10),()->step(100),this::bind,()->cursor=-1};
        int bw=(width-16)/names.length;
        for(int i=0;i<names.length;i++)button(c,names[i],x+8+i*bw,y+height-37,bw-2,26,i==0?MINT:PANEL,i==0?INK:WHITE,actions[i]);
    }
}
