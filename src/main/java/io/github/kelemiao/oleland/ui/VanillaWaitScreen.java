package io.github.kelemiao.oleland.ui;

import io.github.kelemiao.oleland.kernel.execution.TickCommand;
import io.github.kelemiao.oleland.sandbox.VanillaExperiment;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Native protected original or title landing. No game entry without explicit click. */
public final class VanillaWaitScreen extends Screen{
    private final boolean saved,liveSource;
    private Button copy,join,end,keep,pause,step,resume;
    public VanillaWaitScreen(boolean saved,boolean liveSource){super(Component.literal(saved?(liveSource?"原版持久档副本 / VANILLA SAVE":"已关闭纯原版档副本 / CLOSED VANILLA"):"官方原版 / VANILLA 1.21.11"));this.saved=saved;this.liveSource=liveSource;}
    @Override public boolean isPauseScreen(){return liveSource;}
    @Override public boolean shouldCloseOnEsc(){return false;}
    @Override protected void init(){
        copy=addRenderableWidget(Button.builder(Component.literal("复制地址 / Copy"),b->{var addr=VanillaExperiment.address();if(!addr.isEmpty())minecraft.keyboardHandler.setClipboard(addr);})
                .bounds(width/2-116,height/2+12,113,20).build());
        join=addRenderableWidget(Button.builder(Component.literal("本窗口登录 / Join"),b->VanillaExperiment.join())
                .bounds(width/2+3,height/2+12,113,20).build());
        pause=addRenderableWidget(Button.builder(Component.literal("暂停"),b->VanillaExperiment.clock(TickCommand.PAUSE)).bounds(width/2-116,height/2+37,73,20).build());
        step=addRenderableWidget(Button.builder(Component.literal("步进 10"),b->VanillaExperiment.clock(TickCommand.step(10))).bounds(width/2-37,height/2+37,73,20).build());
        resume=addRenderableWidget(Button.builder(Component.literal("恢复"),b->VanillaExperiment.clock(TickCommand.RESUME)).bounds(width/2+42,height/2+37,74,20).build());
        end=addRenderableWidget(Button.builder(Component.literal("结束 / Stop"),b->VanillaExperiment.exit()).bounds(width/2-116,height/2+62,113,20).build());
        keep=addRenderableWidget(Button.builder(Component.literal("保留副本 / Keep"),b->VanillaExperiment.keep()).bounds(width/2+3,height/2+62,113,20).build());
        refresh();
    }
    private void refresh(){
        boolean ready=!VanillaExperiment.address().isEmpty();copy.active=ready;join.active=ready&&!liveSource;join.visible=!liveSource;
        pause.active=step.active=resume.active=ready;
        keep.active=keep.visible=saved&&VanillaExperiment.canKeep();end.active=!"STOP".equals(VanillaExperiment.status());
    }
    @Override public void tick(){refresh();}
    @Override public void render(GuiGraphics g,int mx,int my,float dt){
        super.render(g,mx,my,dt);g.drawCenteredString(font,title,width/2,height/2-76,0xffa7ffc8);
        String state=VanillaExperiment.status(),address=VanillaExperiment.address();
        g.drawCenteredString(font,state,width/2,height/2-59,0xffffffff);
        String words=liveSource?"保留原单人连接。目标按原版保存重载语义独立运行。在另一已独立登录窗口连接。无活态/玩家包冻结桥。":
                saved?"源已关闭且只读核验。目标独立正常原版登录，不写回源。无活态/玩家包冻结桥。":"仅本机官方原版独立服，正常登录。不支持活态移植或玩家输入接纳桥。";
        int y=height/2-45;for(var line:font.split(Component.literal(words),Math.min(width-18,360))){g.drawCenteredString(font,line,width/2,y,0xffffffff);y+=10;}
        if(!address.isEmpty())g.drawCenteredString(font,address,width/2,height/2-2,0xffa7ffc8);
    }
}
