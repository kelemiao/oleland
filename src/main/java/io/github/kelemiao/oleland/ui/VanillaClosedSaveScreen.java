package io.github.kelemiao.oleland.ui;

import io.github.kelemiao.oleland.sandbox.VanillaExperiment;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** No automatic world scan or reading existing profiles. User types one
 * exact folder under this game's own saves and confirms that one copy. */
public final class VanillaClosedSaveScreen extends Screen{
    private final Screen parent;
    private EditBox folder;
    public VanillaClosedSaveScreen(Screen parent){super(Component.literal("选择已关闭纯原版档 / CLOSED VANILLA SAVE"));this.parent=parent;}
    @Override protected void init(){
        var value=folder==null?"":folder.getValue();
        folder=new EditBox(font,width/2-120,height/2-5,240,22,Component.literal("当前游戏 saves 下的直接目录名"));
        folder.setMaxLength(80);folder.setValue(value);
        addRenderableWidget(folder);setInitialFocus(folder);
        addRenderableWidget(Button.builder(Component.literal("确认选中目录 / Review"),b->VanillaExperiment.openClosed(folder.getValue()))
                .bounds(width/2-120,height/2+25,116,20).build());
        addRenderableWidget(Button.builder(Component.literal("返回 / Back"),b->onClose())
                .bounds(width/2+4,height/2+25,116,20).build());
    }
    @Override public boolean isPauseScreen(){return false;}
    @Override public void onClose(){minecraft.setScreen(parent);}
    @Override public void render(GuiGraphics g,int x,int y,float dt){
        super.render(g,x,y,dt);
        g.drawCenteredString(font,title,width/2,height/2-71,0xffa7ffc8);
        int top=height/2-49;
        for(var line:font.split(Component.literal("输入这个游戏 saves 中的直接目录名。源必须已正常关闭、纯原版1.21.11；不会扫描其他存档、自动启动源或写回源。"),Math.min(width-18,360))){
            g.drawCenteredString(font,line,width/2,top,0xffffffff);top+=10;
        }
    }
}
