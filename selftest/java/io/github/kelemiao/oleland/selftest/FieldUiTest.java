package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.compat.*;
import io.github.kelemiao.oleland.sandbox.*;
import io.github.kelemiao.oleland.ui.*;
import net.minecraft.client.Minecraft;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Screenshot;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.lwjgl.glfw.GLFW.*;

/** Exercises the instrument and takes native framebuffer captures. Only present in the dev client. */
final class FieldUiTest implements SelfTestRun.Stage {
    private int step, ticks, oldGui, oldSize, stopped, frames, batch;
    private long worldTime;
    private String oldLang;
    private boolean matrix, directions, hud, reduced;
    private volatile String failure;
    private volatile int written;
    private BlockPos pos;
    private int coverProbe, commandProbe;
    private FieldMotion retiringView;
    private float interruptValue, firstInterrupted=-1;
    private static java.util.Map<?,?> traceTracks(Object screen) {
        try {
            var pages=SignalScreen.class.getDeclaredField("pages");pages.setAccessible(true);
            Object tracker=pages.get(screen);
            var tracks=tracker.getClass().getDeclaredField("tracks");tracks.setAccessible(true);
            return (java.util.Map<?,?>)tracks.get(tracker);
        } catch(ReflectiveOperationException ex){throw new AssertionError(ex);}
    }
    private static FieldMotion track(Object screen,String view) {
        return traceTracks(screen).entrySet().stream().filter(e->e.getKey().toString().equals(view))
                .map(e->(FieldMotion)e.getValue()).findFirst().orElse(null);
    }
    private float firstBack=-1, firstCoverBack=-1;
    private boolean earlyShot,lateShot;
    private void compatibilityHelp(Minecraft mc, SelfTestRun run) {
        var nativeSource=(net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource)mc.getConnection().getSuggestionsProvider();
        var keys=new java.util.ArrayList<String>();
        var forwarding=(net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource)java.lang.reflect.Proxy.newProxyInstance(
                nativeSource.getClass().getClassLoader(),new Class<?>[]{net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource.class},(p,m,args)->{
                    if(m.getName().equals("sendFeedback") && args!=null && args.length==1 &&
                            args[0] instanceof net.minecraft.network.chat.Component c &&
                            c.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t) {
                        keys.add(t.getKey());
                        if(c.getString().isBlank() || c.getString().equals(t.getKey())) throw new AssertionError("missing compatibility translation: "+t.getKey());
                    }
                    return m.invoke(nativeSource,args);
                });
        var prev=mc.screen;
        try {
            int result=ClientCommandManager.getActiveDispatcher().execute("oleland compat",forwarding);
            run.check("field-client-only-compatibility-help",result==1 && mc.screen==prev
                    && io.github.kelemiao.oleland.kernel.CommandRoute.clientOnly("oleland compat")
                    && keys.equals(java.util.List.of("oleland.compat.snapshot.title","oleland.compat.snapshot.translation","oleland.compat.snapshot.display")),
                    "actual local client dispatcher; translated general help delivered; no world or UI action");
        } catch(com.mojang.brigadier.exceptions.CommandSyntaxException ex){throw new AssertionError(ex);}
    }
    private void toolsCommand(Minecraft mc) {
        try {
            ClientCommandManager.getActiveDispatcher().execute("oleland tools",
                    (FabricClientCommandSource)mc.getConnection().getSuggestionsProvider());
        } catch(com.mojang.brigadier.exceptions.CommandSyntaxException e){throw new AssertionError(e);}
    }
    private float coverTurn, panelTurn;
    private long wheelFrame;
    private int wheelFrames, panelWait;
    private boolean fastStart;
    private FieldMotion closingPanel;

    // Dev harness only. Sample the actual clocks used by the renderer without
    // advancing them, injecting time, or adding test hooks to the shipped UI.
    private static FieldMotion clock(Object view, Class<?> owner, String name) {
        try {
            var f=owner.getDeclaredField(name);
            f.setAccessible(true);
            return (FieldMotion)f.get(view);
        } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
    }
    private static float phase(FieldMotion motion) {
        try {
            var f=FieldMotion.class.getDeclaredField("phase");
            f.setAccessible(true);
            return f.getFloat(motion);
        } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
    }
    private final Path dir=Path.of("field-captures");
    @Override public String name(){return "ui/"+step;}
    @Override public long timeoutMillis(){return 180000;}
    private void next(){step++;ticks=0;}
    private void key(Minecraft mc,int code) { mc.screen.keyPressed(new KeyEvent(code,0,0)); }
    private void click(Minecraft mc,double u,double v) {
        var e=new MouseButtonEvent(mc.screen.width*u,mc.screen.height*v,new MouseButtonInfo(0,0));
        mc.screen.mouseClicked(e,false);
        mc.screen.mouseReleased(e);
    }
    private void capture(Minecraft mc,String name) {
        snapshot(mc,name);
        next();
    }
    private void snapshot(Minecraft mc,String name) {
        frames++;
        Screenshot.takeScreenshot(mc.getMainRenderTarget(),image->{
            try(image) {
                Files.createDirectories(dir);
                image.writeToFile(dir.resolve(name+".png"));
                written++;
            } catch(Exception e){ failure=e.toString(); }
        });
    }
    private void fit(Minecraft mc,int width,int height,int gui,int size) {
        mc.getWindow().setWindowed(width,height);
        mc.options.guiScale().set(gui);
        OlelandConfig.setScale(size);
        mc.resizeDisplay();
    }
    @Override public SelfTestRun.Stage tick(Minecraft mc,SelfTestRun run) {
        ticks++;
        if(failure!=null||ticks>480)run.check("field-timeout",false,"step="+step+" "+failure);
        var s=SandboxSession.current();
        if(step==3 && commandProbe>0) {
            if(commandProbe==1 && ticks>=11){
                compatibilityHelp(mc,run);
                run.check("field-command-tools",mc.screen instanceof ToolScreen,"actual /oleland tools dispatcher");
                snapshot(mc,"motion-trace-0-menu");
                key(mc,GLFW_KEY_1);
                run.check("field-menu-to-redstone",mc.screen instanceof SignalScreen,"1 opens redstone HUD");
                commandProbe=2;
                ticks=0;return this;
            }
            if(commandProbe==2) {
                float p=phase(clock(mc.screen,FieldScreen.class,"travel"));
                if(!earlyShot && p>=.18f && p<=.60f){snapshot(mc,"motion-trace-1-early");earlyShot=true;}
                if(!lateShot && p>=.60f && p<1){snapshot(mc,"motion-trace-2-late");lateShot=true;}
                if(p>=1){
                    snapshot(mc,"motion-trace-3-hud");
                    run.check("field-menu-hud-midframes",earlyShot&&lateShot,"captured two distinct in-flight poses");
                    key(mc,GLFW_KEY_L); commandProbe=4;ticks=0;
                }
                return this;
            }
            if(commandProbe==4) {
                var events=track(mc.screen,"EVENTS");
                if(events!=null && phase(events)>=.20f) {
                    key(mc,GLFW_KEY_D);commandProbe=5;ticks=0;
                }
                return this;
            }
            if(commandProbe==5) {
                var dial=track(mc.screen,"DIAL");
                if(dial!=null && phase(dial)>=.13f) {
                    retiringView=dial;interruptValue=phase(dial);
                    key(mc,GLFW_KEY_C);
                    ScreenEvents.afterRender(mc.screen).register((v,g,x,y,d)->{
                        if(firstInterrupted<0)firstInterrupted=phase(retiringView);
                    });
                    commandProbe=6;ticks=0;
                }
                return this;
            }
            if(commandProbe==6 && ticks>=10) {
                run.check("field-rapid-three-pages",firstInterrupted>=0 && firstInterrupted<=interruptValue &&
                        traceTracks(mc.screen).size()==1 && track(mc.screen,"COMPARE")!=null,
                        "EVENTS / DIAL / COMPARE; retiring dial="+interruptValue+" first="+firstInterrupted+
                        "; final active tracks="+traceTracks(mc.screen).size());
                key(mc,GLFW_KEY_ESCAPE);key(mc,GLFW_KEY_ESCAPE);
                commandProbe=3;ticks=0;return this;
            }
            if(commandProbe==3 && ticks>=10) {next();return this;}
            return this;
        }
        if(step==4) {
            var cover=clock(mc.screen,ToolScreen.class,"coverMotion");
            float value=phase(cover);
            switch(coverProbe) {
                case 0 -> {
                    if(ticks<30)return this; // More than the entire 1080 ms intro on the menu.
                    run.check("field-cover-idle",value==0,"hidden cover phase="+value);
                    click(mc,.07,.075); coverProbe++; return this;
                }
                case 1 -> {
                    if(value<.36f)return this;
                    run.check("field-cover-forward",value<.9f,"first cover mid-entry phase="+value);
                    snapshot(mc,"cover-layer-forward");
                    coverTurn=value; key(mc,GLFW_KEY_ENTER);
                    ScreenEvents.afterRender(mc.screen).register((screen,g,x,y,d)->{
                        if(firstCoverBack<0)firstCoverBack=phase(cover);
                    });
                    coverProbe++; return this;
                }
                case 2 -> {
                    if(value>=coverTurn-.07f)return this;
                    run.check("field-cover-first-return",firstCoverBack>=0 && firstCoverBack<=coverTurn,
                            "last visible="+coverTurn+", first return frame="+firstCoverBack);
                    run.check("field-cover-reverse",value>0,"turned at "+coverTurn+", reversed to "+value);
                    snapshot(mc,"cover-layer-reverse"); coverProbe++; return this;
                }
                case 3 -> {
                    if(value>0)return this;
                    click(mc,.07,.075); coverProbe++; return this;
                }
                default -> { if(value<1)return this; }
            }
        }
        if(step==10 && ticks==10)key(mc,GLFW_KEY_ENTER);
        if(step==10 && ticks==21) {snapshot(mc,"source-zh");key(mc,GLFW_KEY_RIGHT);}
        if(step==10 && ticks==32) {snapshot(mc,"projection-zh");key(mc,GLFW_KEY_ESCAPE);}
        if(step==10 && ticks<42)return this;
        if(step==7 && ticks==4)snapshot(mc,"wheel-opening");
        // Client ticks can catch up in batches without a render between them.
        if(step==8 && ticks-panelWait==3 && phase(clock(mc.screen,FieldScreen.class,"travel"))==0) {
            panelWait++;
            return this;
        }
        if(step==8 && ticks-panelWait==5 && firstBack<0) {
            panelWait++;
            return this;
        }
        if(step==8 && ticks-panelWait==10)snapshot(mc,"panel-opening");
        if(step==8 && ticks-panelWait==3) {
            closingPanel=clock(mc.screen,FieldScreen.class,"travel");
            float start=phase(closingPanel);
            // Simulate input arriving after a missed render. Never advance to an
            // unobserved position before starting to reverse.
            java.util.concurrent.locks.LockSupport.parkNanos(120_000_000L);
            key(mc,GLFW_KEY_ESCAPE);
            panelTurn=phase(closingPanel);
            ScreenEvents.afterRender(mc.screen).register((screen,g,x,y,d)->{
                if(firstBack<0)firstBack=phase(closingPanel);
            });
            run.check("field-reverse",mc.screen instanceof ToolScreen,"return during the opening transition");
            run.check("field-panel-continuous",start>0 && panelTurn==start && panelTurn<1,
                    "opening phase "+start+" -> Esc "+panelTurn+" without endpoint snap");
        }
        if(step==8 && ticks-panelWait==5) {
            float back=phase(closingPanel);
            run.check("field-panel-first-return",firstBack>=0 && firstBack<=panelTurn,
                    "120 ms render gap; last="+panelTurn+" first="+firstBack);
            run.check("field-panel-reversing",back<panelTurn,"closing phase "+panelTurn+" -> "+back);
            snapshot(mc,"panel-reverse");
        }
        if(step==8 && ticks-panelWait==6)key(mc,GLFW_KEY_2);
        if(step==8 && ticks-panelWait<16)return this;
        if(step>2 && ticks<9)return this;
        switch(step) {
            case 0 -> {
                oldLang=mc.getLanguageManager().getSelected();
                oldGui=mc.options.guiScale().get();oldSize=OlelandConfig.uiScale();
                matrix=OlelandConfig.matrix();directions=OlelandConfig.directions();
                hud=OlelandConfig.sandboxHud();reduced=OlelandConfig.reduceMotion();
                OlelandConfig.setSandboxHud(true);OlelandConfig.setReduceMotion(false);
                OlelandConfig.setMatrix(false);OlelandConfig.setDirections(false);
                mc.getLanguageManager().setSelected("zh_cn");
                mc.getLanguageManager().onResourceManagerReload(mc.getResourceManager());
                fit(mc,1280,720,2,100);
                FrameClock.mark();
                run.check("field-enter",SandboxManager.enter(),"ask for sandbox");
                next();
            }
            case 1 -> {
                if(s!=null && s.inCharge() && SandboxManager.state()==SandboxManager.State.ACTIVE && !s.isSimulationFrozenForTakeIn()) {
                    run.note("field entry max gap ms="+FrameClock.longestPauseMillis());
                    FrameClock.mark();
                    pos=mc.player.blockPosition().above(3);
                    s.server().execute(()->{
                        var level=s.server().sandboxLevel();
                        level.setBlockAndUpdate(pos,Blocks.REDSTONE_BLOCK.defaultBlockState());
                        level.setBlockAndUpdate(pos.east(),Blocks.HOPPER.defaultBlockState());
                    });
                    SignalRecorder.request(s,SignalRecorder.Action.BIND,0,pos,SignalRecorder.Stop.OFF);
                    SignalRecorder.request(s,SignalRecorder.Action.BIND,1,pos.east(),SignalRecorder.Stop.OFF);
                    next();
                }
            }
            case 2 -> {
                var v=s.signals.read();
                if(v.history().size()<12 || ticks<50)return this;
                run.check("field-probes",v.at(v.last()).at(0).power()==15 && v.at(v.last()).at(1).slots().size()==5,"redstone + hopper");
                run.note("field active max gap ms="+FrameClock.longestPauseMillis());
                capture(mc,"hud");
            }
            case 3 -> {
                mc.getToastManager().clear();
                toolsCommand(mc);commandProbe=1;ticks=0;
            }
            case 4 -> { capture(mc,"cover");click(mc,.16,.60); }
            case 5 -> { capture(mc,"tools");key(mc,GLFW_KEY_V); }
            case 6 -> {
                capture(mc,"directions");
                FieldMotion wheel=clock(mc.screen,ToolScreen.class,"wheelMotion");
                key(mc,GLFW_KEY_G);
                long start=System.nanoTime();
                ScreenEvents.afterRender(mc.screen).register((screen,g,x,y,d)->{
                    long now=System.nanoTime();
                    if(step!=7 || now-wheelFrame<15_000_000L)return;
                    wheelFrame=now;
                    long ms=(now-start)/1_000_000L;
                    float radius=phase(wheel);
                    if(ms>=45 && ms<=200 && radius>ms/380f+.20f && radius<1)fastStart=true;
                    String frame="wheel-path-"+(1000+wheelFrames++);
                    run.note(frame+" ms="+ms+" radius="+radius);

                });
            }
            case 7 -> {
                for (float depth : new float[]{.65f, 1, 1.35f, 1.85f, 2.35f, 2.95f, 4}) {
                    float previous=0;
                    for (int i=0;i<=240;i++) {
                        float p=FieldMotion.out(i/240f);
                        float current=FieldMotion.layer(p,depth);
                        float sum=FieldMotion.coverage(p,depth)+FieldMotion.coverage(1-p,depth);
                        if (current<previous || current>1 || Math.abs(sum-1)>1e-5)
                            throw new AssertionError("Layer discontinuity at "+i+" depth "+depth);
                        if (FieldMotion.glyphOpacity(p)>0 && FieldMotion.glyphOpacity(1-p)>0)
                            throw new AssertionError("Text overlaps at "+i+" depth "+depth);
                        previous=current;
                    }
                }
                run.check("field-layer-continuity",true,"7 depths, 241 samples each, complementary exit");
                run.check("field-glyph-handoff",FieldMotion.glyphOpacity(0)==0 && FieldMotion.glyphOpacity(.5f)==0
                        && FieldMotion.glyphOpacity(1)==1,"no outgoing/incoming glyph overlap");
                float quarter=FieldMotion.out(.25f);
                float heading=FieldMotion.layer(quarter,1.35f),footer=FieldMotion.layer(quarter,2.95f);
                run.check("field-fast-layered-motion",quarter>.78f && quarter<.84f && heading-footer>.30f
                        && FieldMotion.out(0)==0 && FieldMotion.out(1)==1,
                        "quarter="+quarter+", heading="+heading+", footer="+footer);
                run.check("field-wheel-deceleration",fastStart,"wheel radius leads linear time by over 20 percentage points");
                capture(mc,"wheel");key(mc,GLFW_KEY_2);
            }
            case 8 -> { capture(mc,"chunks");key(mc,GLFW_KEY_V); }
            case 9 -> { capture(mc,"border"); mc.setScreen(new OlelandConfigScreen(null)); }
            case 10 -> {
                capture(mc,"settings");
                key(mc,GLFW_KEY_E);
                key(mc,GLFW_KEY_V);
            }
            case 11 -> {capture(mc,"matrix");key(mc,GLFW_KEY_H);}
            case 12 -> {capture(mc,"hud-fit");key(mc,GLFW_KEY_ESCAPE);key(mc,GLFW_KEY_M);}
            case 13 -> {capture(mc,"route");mc.setScreen(new SignalScreen(null));key(mc,GLFW_KEY_SPACE);}
            case 14 -> {
                var v=s.signals.read();
                run.check("field-pause",v.frozen(),"sandbox only");
                stopped=v.last();
                worldTime=v.at(stopped).worldTime();
                var mouse=new MouseButtonInfo(0,0);
                var start=new MouseButtonEvent(mc.screen.width*.42,mc.screen.height*.75,mouse);
                var end=new MouseButtonEvent(mc.screen.width*.63,start.y(),mouse);
                mc.screen.mouseClicked(start,false);
                boolean dragged=mc.screen.mouseDragged(end,end.x()-start.x(),0);
                mc.screen.mouseReleased(end);
                run.check("field-drag",dragged&&!mc.screen.mouseDragged(start,start.x()-end.x(),0),"waveform drag and release");
                key(mc,GLFW_KEY_END);
                capture(mc,"trace");
            }
            case 15 -> {
                run.check("field-still",stopped==s.signals.read().last(),"stable while paused");
                click(mc,.29,.048); next();
            }
            case 16 -> {
                var v=s.signals.read();
                int count=batch==0?1:batch==1?10:100;
                if(v.last()<stopped+count && ticks<count*3+12)return this;
                run.check("field-step-"+count,v.last()==stopped+count && v.at(v.last()).worldTime()==worldTime+count,
                        "before="+stopped+" after="+v.last()+", game time "+worldTime+" → "+v.at(v.last()).worldTime());
                stopped=v.last();
                worldTime=v.at(stopped).worldTime();
                if(batch<2) {
                    key(mc,batch++==0?GLFW_KEY_J:GLFW_KEY_K);
                    ticks=0;
                    return this;
                }
                key(mc,GLFW_KEY_A);key(mc,GLFW_KEY_SPACE);next();
            }
            case 17 -> {
                SignalRecorder.request(s,SignalRecorder.Action.ARM,0,null,SignalRecorder.Stop.FALL);
                s.server().execute(()->s.server().sandboxLevel().setBlockAndUpdate(pos,Blocks.GLASS.defaultBlockState()));
                next();
            }
            case 18 -> {
                var v=s.signals.read();
                run.check("field-breakpoint",v.frozen()&&v.stopped()>=0&&!v.events().isEmpty(),"stopped at "+v.stopped());
                run.check("field-difference",v.difference(0)==v.stopped()&&v.events().getLast().gt()==v.stopped(),"diff at "+v.difference(0));
                key(mc,GLFW_KEY_C);next();
            }
            case 19 -> {capture(mc,"compare");key(mc,GLFW_KEY_L);}
            case 20 -> {capture(mc,"events");key(mc,GLFW_KEY_V);}
            case 21 -> {capture(mc,"timing");key(mc,GLFW_KEY_D);step=41;}
            case 41 -> {
                capture(mc,"dial");
                var mouse=new MouseButtonInfo(0,0);
                var a=new MouseButtonEvent(mc.screen.width*.345,mc.screen.height*.24,mouse);
                var b=new MouseButtonEvent(mc.screen.width*.414,mc.screen.height*.27,mouse);
                mc.screen.mouseClicked(a,false);
                run.check("field-dial",mc.screen.mouseDragged(b,b.x()-a.x(),b.y()-a.y()),"scrub on dial");
                mc.screen.mouseReleased(b);
                key(mc,GLFW_KEY_END);key(mc,GLFW_KEY_ESCAPE);key(mc,GLFW_KEY_V);
            }
            case 42 -> {capture(mc,"probe");key(mc,GLFW_KEY_V);}
            case 43 -> {capture(mc,"along");key(mc,GLFW_KEY_B);}
            case 44 -> {
                capture(mc,"breakpoint");
                stopped=s.signals.read().last();
                s.server().execute(()->{
                    var level=s.server().sandboxLevel();
                    level.setBlockAndUpdate(pos,Blocks.REDSTONE_BLOCK.defaultBlockState());
                    level.setBlockAndUpdate(pos,Blocks.GLASS.defaultBlockState());
                });
            }
            case 45 -> {
                var v=s.signals.read();
                long edges=v.events().stream().filter(e->e.lane()==0&&e.gt()==stopped).count();
                run.check("field-paused-edges",v.frozen()&&v.last()==stopped&&edges>=3,"edges on frozen GT "+stopped+" = "+edges);
                key(mc,GLFW_KEY_ESCAPE);key(mc,GLFW_KEY_ESCAPE);
                next();
            }
            case 46 -> {
                capture(mc,"paused");
                mc.setScreen(new SignalScreen(null));
                key(mc,GLFW_KEY_2);key(mc,GLFW_KEY_H);step=22;
            }
            case 22 -> {capture(mc,"hopper");key(mc,GLFW_KEY_V);}
            case 23 -> {capture(mc,"hoppers");key(mc,GLFW_KEY_T);}
            case 24 -> {capture(mc,"tnt");key(mc,GLFW_KEY_SPACE);mc.setScreen(new OlelandHurtScreen(null,Component.literal("原世界本体受到伤害")));}
            case 25 -> {capture(mc,"hurt");key(mc,GLFW_KEY_V);step=47;}
            case 47 -> {capture(mc,"banner");key(mc,GLFW_KEY_ENTER);step=26;}
            case 26 -> {capture(mc,"exit");key(mc,GLFW_KEY_V);}
            case 27 -> {capture(mc,"bounds");key(mc,GLFW_KEY_Q);}
            case 28 -> {capture(mc,"projection");key(mc,GLFW_KEY_ESCAPE);key(mc,GLFW_KEY_ESCAPE);key(mc,GLFW_KEY_D);}
            case 29 -> {capture(mc,"discard");key(mc,GLFW_KEY_ENTER);}
            case 30 -> {
                run.check("field-cancel",mc.screen==null&&SandboxManager.state()==SandboxManager.State.ACTIVE,"cancel stays in sandbox");
                fit(mc,854,480,1,150);mc.setScreen(new OlelandConfigScreen(null));key(mc,GLFW_KEY_E);next();
            }
            case 31 -> {capture(mc,"small");fit(mc,640,820,2,150);mc.setScreen(new OlelandExitScreen(null));}
            case 32 -> {capture(mc,"portrait");mc.setScreen(new SignalScreen(null));}
            case 33 -> {capture(mc,"portrait-trace");fit(mc,1600,600,2,80);mc.setScreen(new OlelandConfigScreen(null));}
            case 34 -> {capture(mc,"wide");fit(mc,1440,900,3,150);mc.setScreen(new ToolScreen(null,false));}
            case 35 -> {
                capture(mc,"large");
                click(mc,.909,.50);
                run.check("field-click-after-resize",mc.screen instanceof ChunkScreen,"direction at 150% GUI 3");
                fit(mc,1920,1080,4,100);
                mc.getLanguageManager().setSelected("en_us");
                mc.getLanguageManager().onResourceManagerReload(mc.getResourceManager());
                mc.setScreen(new OlelandConfigScreen(null));
                OlelandConfig.setMatrix(false);OlelandConfig.setReduceMotion(true);
                key(mc,GLFW_KEY_Q);key(mc,GLFW_KEY_E);
                key(mc,GLFW_KEY_ENTER);step=48;
            }
            case 48 -> {
                capture(mc,"source-en");
                key(mc,GLFW_KEY_ESCAPE);key(mc,GLFW_KEY_DOWN);key(mc,GLFW_KEY_ENTER);
            }
            case 49 -> {
                capture(mc,"animation-en");
                key(mc,GLFW_KEY_ESCAPE);key(mc,GLFW_KEY_Q);key(mc,GLFW_KEY_E);
                key(mc,GLFW_KEY_UP);key(mc,GLFW_KEY_ENTER);
                run.check("field-hud-off",!OlelandConfig.sandboxHud(),"disable HUD via the settings page");
                boolean force=OlelandConfig.forceLoadSandbox(),leave=OlelandConfig.leaveWhenHurt();
                key(mc,GLFW_KEY_Q);key(mc,GLFW_KEY_ENTER);key(mc,GLFW_KEY_V);
                run.check("field-config",OlelandConfig.forceLoadSandbox()!=force&&OlelandConfig.matrix(),"change and switch layout");
                key(mc,GLFW_KEY_R);
                run.check("field-config-reset",!OlelandConfig.sandboxHud()&&!OlelandConfig.forceLoadSandbox()&&!OlelandConfig.leaveWhenHurt(),"group reset keeps the HUD off");
                OlelandConfig.setForceLoadSandbox(force);OlelandConfig.setLeaveWhenHurt(leave);
                key(mc,GLFW_KEY_Q);
            }
            case 50 -> {
                capture(mc,"network-en");
                key(mc,GLFW_KEY_T);
                run.check("field-tool-without-hud",mc.screen instanceof ToolScreen,"tools available with HUD off");
                key(mc,GLFW_KEY_ENTER);
            }
            case 51 -> {
                capture(mc,"tools-en");
                mc.getLanguageManager().setSelected("zh_cn");
                mc.getLanguageManager().onResourceManagerReload(mc.getResourceManager());
                OlelandConfig.setSandboxHud(true);OlelandConfig.setReduceMotion(reduced);
                fit(mc,1440,900,3,150);mc.setScreen(new OlelandExitScreen(null));step=36;
            }
            case 36 -> {capture(mc,"large-exit");key(mc,GLFW_KEY_D);key(mc,GLFW_KEY_Y);}
            case 37 -> {
                if(SandboxManager.state()==SandboxManager.State.IDLE && s==null) {
                    run.check("field-left",mc.screen==null,"discard and return");
                    capture(mc,"returned");
                }
            }
            case 38 -> {
                if(written!=frames || !LogicProbe.done())return this;
                LogicProbe.verify(run);
                mc.getLanguageManager().setSelected(oldLang);
                mc.getLanguageManager().onResourceManagerReload(mc.getResourceManager());
                OlelandConfig.setMatrix(matrix);OlelandConfig.setDirections(directions);
                OlelandConfig.setSandboxHud(hud);OlelandConfig.setReduceMotion(reduced);
                fit(mc,854,480,oldGui,oldSize);
                run.check("field-captures",written>20,"saved "+written+" captures");
                return null;
            }
            default -> throw new AssertionError();
        }
        return this;
    }
}
