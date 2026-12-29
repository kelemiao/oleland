package io.github.kelemiao.oleland.ui;

import io.github.kelemiao.oleland.sandbox.PreservedFabricFork;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** A real native pause screen in the source window. No keybind exports data or
 * disconnects the source. The source wire remains fenced until the child's retirement. */
public final class PreservedForkScreen extends Screen {
    private Button copy,stop,keep,here;
    public PreservedForkScreen(){super(Component.translatable("oleland.fork.title"));}
    @Override public boolean isPauseScreen(){return true;}
    @Override public boolean shouldCloseOnEsc(){return false;}
    @Override protected void init(){
        copy=addRenderableWidget(Button.builder(Component.translatable("oleland.fork.copy"),b->{
            var a=PreservedFabricFork.address();if(!a.isEmpty())minecraft.keyboardHandler.setClipboard(a);
        }).bounds(width/2-100,height/2+18,98,20).build());
        here=addRenderableWidget(Button.builder(Component.translatable("oleland.here.button"),b->PreservedFabricFork.askHere())
                .bounds(width/2+2,height/2+18,98,20).build());
        stop=addRenderableWidget(Button.builder(Component.translatable("oleland.fork.return"),b->PreservedFabricFork.exit())
                .bounds(width/2-100,height/2+43,200,20).build());
        keep=addRenderableWidget(Button.builder(Component.translatable("oleland.fork.keep"),b->PreservedFabricFork.keepAndExit())
                .bounds(width/2-100,height/2+67,200,20).build());
        refresh();
    }
    private void refresh(){here.active=PreservedFabricFork.canVisit();keep.active=keep.visible=PreservedFabricFork.canKeep();copy.active=!PreservedFabricFork.address().isEmpty();stop.active=!"STOP".equals(PreservedFabricFork.status());}
    @Override public void tick(){refresh();}
    @Override public void render(GuiGraphics g,int mx,int my,float dt){
        super.render(g,mx,my,dt);
        g.drawCenteredString(font,title,width/2,height/2-66,0xffa7ffc8);
        String phase=PreservedFabricFork.status();
        var body=Component.translatable("oleland.fork."+switch(phase){
            case "JOIN"->"join";case "ACTIVE"->"active";case "STOP"->"stop";default->"wait";
        });
        int y=height/2-46;
        for(var line:font.split(body,Math.min(width-20,330))){g.drawCenteredString(font,line,width/2,y,0xffffffff);y+=10;}
        String address=PreservedFabricFork.address();
        if(!address.isEmpty())g.drawCenteredString(font,address,width/2,height/2+1,0xffa7ffc8);
    }
}