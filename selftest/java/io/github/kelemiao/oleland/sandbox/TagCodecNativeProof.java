package io.github.kelemiao.oleland.sandbox;

import io.netty.buffer.Unpooled;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import java.util.List;

/** Runs the actual transformed game codec. The same named set is reused deliberately; no live
 * player registry or tag is changed. Check both the actual native wire contents and the named alternative. */
public final class TagCodecNativeProof {
    private static boolean form(RegistryAccess target,HolderSet.Named<Block> set,boolean direct) {
        var buf=new RegistryFriendlyByteBuf(Unpooled.buffer(),target);
        try {
            ByteBufCodecs.holderSet(Registries.BLOCK).encode(buf,set);
            int header=buf.readVarInt();
            if(!direct) return header==0 && buf.readIdentifier().equals(set.key().location()) && !buf.isReadable();
            if(header!=set.size()+1 || set.size()==0) return false;
            for(var block:set) if(buf.readVarInt()!=BuiltInRegistries.BLOCK.getId(block.value()))return false;
            return !buf.isReadable();
        } finally {buf.release();}
    }
    public static boolean separate() {
        var missing=new RegistryAccess.ImmutableRegistryAccess(List.of(BuiltInRegistries.BLOCK));
        var known=new RegistryAccess.ImmutableRegistryAccess(List.of(BuiltInRegistries.BLOCK));
        var ordinary=new RegistryAccess.ImmutableRegistryAccess(List.of(BuiltInRegistries.BLOCK));
        // emptyNamed is a construction-only sentinel: get/iterator intentionally throw even
        // after an attempted bind. Use the actual frozen runtime tag and do not mutate it.
        var shared=BuiltInRegistries.BLOCK.get(net.minecraft.tags.BlockTags.PLANKS).orElseThrow();
        var a=new TagsApart.Names(); a.direct(shared);
        TagsApart.publish(missing,a); TagsApart.publish(known,new TagsApart.Names());
        return form(missing,shared,true) && form(known,shared,false) && form(ordinary,shared,false) && form(missing,shared,true);
    }
    private TagCodecNativeProof(){}
}
