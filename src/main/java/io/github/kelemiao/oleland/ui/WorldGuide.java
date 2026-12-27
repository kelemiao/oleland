package io.github.kelemiao.oleland.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Projected UI guides only. No modification to the level renderer or to the block being inspected. */
final class WorldGuide {
    private WorldGuide() {}
    static boolean visible(FieldCanvas c, BlockPos pos) {
        return screen(pos.getCenter())!=null;
    }
    static Vec3 screen(Vec3 point) {
        var v=Minecraft.getInstance().gameRenderer.projectPointToScreen(point);
        return v.z>0 && v.z<1 && Math.abs(v.x)<1 && Math.abs(v.y)<1?v:null;
    }
    static void outline(FieldCanvas c,BlockPos pos,int color) {
        Vec3[] v=new Vec3[8];
        for(int i=0;i<8;i++) {
            v[i]=screen(new Vec3(pos.getX()+(i&1),pos.getY()+((i>>1)&1),pos.getZ()+((i>>2)&1)));
            if(v[i]==null)continue;
            for(int b=1;b<=4;b*=2)if((i&b)!=0 && v[i-b]!=null)line(c,v[i-b],v[i],color);
        }
    }
    static void line(FieldCanvas c,Vec3 a,Vec3 b,int color) {
        c.line((float)(a.x+1)*c.w/2,c.projectY(a.y),
                (float)(b.x+1)*c.w/2,c.projectY(b.y),1.25f,color);
    }

    /** Draw the selected 16×16 footprint on the plane at the player's feet. */
    static void chunk(FieldCanvas c,int cx,int cz,int y,int color,int dx,int dz) {
        Vec3[] previous=new Vec3[17];
        for(int z=0;z<=16;z++) {
            Vec3 left=null;
            for(int x=0;x<=16;x++) {
                Vec3 v=screen(new Vec3(cx*16+x,y+.04,cz*16+z));
                if(v!=null) {
                    if(left!=null)line(c,left,v,z==8+dz*8 && dz!=0?FieldCanvas.WARN:
                            z==0||z==16?color:(color&0xffffff)|0x44000000);
                    if(previous[x]!=null)line(c,previous[x],v,x==8+dx*8 && dx!=0?FieldCanvas.WARN:
                            x==0||x==16?color:(color&0xffffff)|0x44000000);
                }
                previous[x]=v;
                left=v;
            }
        }
    }
}
