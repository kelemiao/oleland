package io.github.kelemiao.oleland.ui;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.snapshot.LitematicaSource;
import io.github.kelemiao.oleland.snapshot.WorldSnapshot;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import java.util.ArrayList;
import java.util.List;
import static io.github.kelemiao.oleland.ui.FieldCanvas.*;
import static org.lwjgl.glfw.GLFW.*;

/** Compare one loaded layer with the source in world coordinates. No writes or material placement. */
public final class ProjectionScreen extends FieldScreen {
    private record Difference(BlockPos pos,String block) {}
    private final SandboxSession session=SandboxSession.current();
    private final List<Difference> differences=new ArrayList<>();
    private WorldSnapshot source;
    private boolean projected, outlines;
    private final PageTrack<Boolean> pages=new PageTrack<>();
    private int x,z,layer,index;
    private String error="";
    private long sampled=Long.MIN_VALUE;

    private final boolean preferProjection;
    public ProjectionScreen(Screen parent) { this(parent,false); }
    public ProjectionScreen(Screen parent,boolean preferProjection) {
        super(parent,tr("投影核对","Layer check"));
        this.preferProjection=preferProjection;
    }
    @Override protected void init() {
        super.init();
        if(source!=null||session==null||minecraft.player==null)return;
        source=session.snapshot();
        BlockPos p=minecraft.hitResult instanceof BlockHitResult hit && hit.getType()==HitResult.Type.BLOCK?
                hit.getBlockPos():minecraft.player.blockPosition();
        x=p.getX()>>4;z=p.getZ()>>4;layer=p.getY();
        if(preferProjection)source();
    }
    private void source() {
        if(projected){
            source=session.snapshot();
            projected=false;
            error="";
        } else try {
            source=LitematicaSource.capture(minecraft.level);
            projected=true;
            error="";
        } catch(IllegalStateException e) {
            error=tr("未读取到启用的 Litematica 放置，仍在核对快照。","No active Litematica placement. Using the snapshot.");
        }
        index=0;sampled=Long.MIN_VALUE;
    }
    private void shift(int d) {
        layer=Math.clamp(layer+d,minecraft.level.getMinY(),minecraft.level.getMaxY());
        sampled=Long.MIN_VALUE;index=0;
    }
    private void next(int d) { if(!differences.isEmpty())index=Math.floorMod(index+d,differences.size()); }
    @Override protected boolean wheel(int d) { shift(-d);return true; }
    @Override protected boolean key(int k) {
        switch(k) {
            case GLFW_KEY_UP -> shift(1);
            case GLFW_KEY_DOWN -> shift(-1);
            case GLFW_KEY_LEFT -> next(-1);
            case GLFW_KEY_RIGHT -> next(1);
            case GLFW_KEY_Q -> source();
            case GLFW_KEY_E -> outlines=!outlines;
            default -> {return false;}
        }
        return true;
    }
    private void sample() {
        long tick=minecraft.level.getGameTime();
        if(sampled==tick)return;
        sampled=tick;
        differences.clear();
        if(!source.hasChunk(x,z)||!minecraft.level.hasChunk(x,z))return;
        for(int i=0;i<256;i++) {
            var pos=new BlockPos((x<<4)+i%16,layer,(z<<4)+i/16);
            var expected=source.getBlockState(pos);
            if(expected.isAir()||expected==minecraft.level.getBlockState(pos))continue;
            differences.add(new Difference(pos,expected.getBlock().getName().getString()));
        }
        index=Math.min(index,Math.max(0,differences.size()-1));
    }
    @Override protected void draw(FieldCanvas c) {
        if(session==null||session!=SandboxSession.current()||source==null||minecraft.level==null)return;
        sample();
        int cyan=0xff66f2fc;
        c.part(Part.WORLD);
        for(int i=0;i<differences.size();i++)if(i!=index&&i<24)WorldGuide.outline(c,differences.get(i).pos(),0xa966f2fc);
        if(!differences.isEmpty())WorldGuide.outline(c,differences.get(index).pos(),WARN);
        pages.draw(c,outlines,only->panel(c,only,cyan));
    }
    private void panel(FieldCanvas c,boolean only,int cyan) {
        if(!only) {
            int x0=c.left, y=Math.max(15,(c.h-288)/2),w=255;
            c.part(Part.BODY);
            c.box(x0,y,w,267,PANEL);
            c.box(x0,y,w,3,cyan);
            c.part(Part.HEADER);
            c.bold(projected?"L I T E M A T I C A   /   01":"S N A P S H O T   /   01",x0+14,y+17,10,cyan,w-28);
            c.part(Part.HEADER);
            c.bold(projected?tr("投影核对","Projection"):tr("快照核对","Snapshot"),x0+14,y+39,24,WHITE,w-28);
            c.label("CHUNK  "+x+", "+z+"     /     Y  "+layer,x0+14,y+76,13,WHITE,w-28);
            c.part(Part.CONTROLS);
            button(c,tr("↓  下层","↓ Lower"),x0+14,y+101,111,26,0xff283430,WHITE,()->shift(-1));
            button(c,tr("↑  上层","↑ Higher"),x0+129,y+101,111,26,cyan,INK,()->shift(1));
            String msg=!source.hasChunk(x,z)||!minecraft.level.hasChunk(x,z)?tr("此区块无可对照数据","No matching chunk"):
                    differences.isEmpty()?tr("本层所需方块均匹配","Required blocks match"):
                    (index+1)+" / "+differences.size()+"   "+differences.get(index).block()+"    "+differences.get(index).pos().toShortString();
            c.label(msg,x0+14,y+140,12,cyan,w-28);
            button(c,tr("← 上一处","← Prev"),x0+14,y+159,111,23,INK,WHITE,()->next(-1));
            button(c,tr("下一处 →","Next →"),x0+129,y+159,111,23,INK,WHITE,()->next(1));
            button(c,projected?tr("[Q] 原始快照","[Q] Snapshot"):tr("[Q] 读取 Litematica 放置","[Q] Read placement"),x0+14,y+191,226,26,0xff23312b,WHITE,this::source);
            c.wrap(error.isEmpty()?tr("核对本区块的非空气方块状态。橙色轮廓指向所选差异。","Checks required blocks in this chunk. Orange marks the selection."):error,x0+14,y+225,w-28,10,2,MUTED);
        }
        c.part(Part.FOOT);
        c.box(0,c.h-42,c.w,42,PANEL);
        footer(c,tr("返回     ↑↓ 换层     ←→ 选择差异     E 轮廓","Back    ↑↓ Layer    ←→ Difference    E Outline"),false);
    }
}
