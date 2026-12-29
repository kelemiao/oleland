package io.github.kelemiao.oleland.sandbox;

import io.netty.buffer.Unpooled;
import com.mojang.serialization.Lifecycle;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.level.block.Blocks;
import java.util.Map;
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
            for(var block:set) if(buf.readVarInt()!=target.lookupOrThrow(Registries.BLOCK).asHolderIdMap().getId(block))return false;
            return !buf.isReadable();
        } finally {buf.release();}
    }
    private static MappedRegistry<Block> isolated(boolean hasTag) {
        var registry=new MappedRegistry<Block>(Registries.BLOCK,Lifecycle.stable(),false);
        Registry.register(registry,BuiltInRegistries.BLOCK.getKey(Blocks.OAK_PLANKS),Blocks.OAK_PLANKS);
        Registry.register(registry,BuiltInRegistries.BLOCK.getKey(Blocks.BIRCH_PLANKS),Blocks.BIRCH_PLANKS);
        registry.freeze();
        if(hasTag) {
            var values=List.<net.minecraft.core.Holder<Block>>of(
                    registry.getOrThrow(Blocks.OAK_PLANKS.builtInRegistryHolder().unwrapKey().orElseThrow()),
                    registry.getOrThrow(Blocks.BIRCH_PLANKS.builtInRegistryHolder().unwrapKey().orElseThrow()));
            registry.prepareTagReload(new TagLoader.LoadResult<>(registry.key(),Map.of(BlockTags.PLANKS,values))).apply();
        }
        return registry;
    }
    public static boolean separate() {
        // Two independent actual native registries have matching IDs; only one source knows
        // the name. Reuse the same actual bound set across registered and ordinary targets.
        var missingRegistry=isolated(false);
        var knownRegistry=isolated(true);
        var missingSource=new RegistryAccess.ImmutableRegistryAccess(List.of(missingRegistry));
        var knownSource=new RegistryAccess.ImmutableRegistryAccess(List.of(knownRegistry));
        var missing=new RegistryAccess.ImmutableRegistryAccess(List.of(missingRegistry));
        var known=new RegistryAccess.ImmutableRegistryAccess(List.of(knownRegistry));
        var ordinary=new RegistryAccess.ImmutableRegistryAccess(List.of(knownRegistry));
        var shared=knownRegistry.get(BlockTags.PLANKS).orElseThrow();
        var a=new TagsApart.Names(missingSource,()->true);
        a.remember(shared,shared.key(),shared.stream().map(h->(net.minecraft.core.Holder<?>)h).collect(java.util.stream.Collectors.toUnmodifiableList()));
        var b=new TagsApart.Names(knownSource,()->true);
        TagsApart.publish(missing,a); TagsApart.publish(known,b);
        boolean result=form(missing,shared,true) && form(known,shared,false)
                && form(ordinary,shared,false) && form(missing,shared,true);
        a.retire();b.retire();
        return result;
    }
    private TagCodecNativeProof(){}
}
