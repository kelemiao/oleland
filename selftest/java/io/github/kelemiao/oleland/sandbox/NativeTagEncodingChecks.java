package io.github.kelemiao.oleland.sandbox;

import com.mojang.serialization.Lifecycle;
import io.github.kelemiao.oleland.mixin.session.HolderSetNamedAccessor;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderOwner;
import net.minecraft.core.HolderSet;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/** Test-only native holder and registry controls. Never mutates the actual source registry. */
public final class NativeTagEncodingChecks {
    private final RegistryAccess source,target;
    private final HolderSet.Named<Item> set;
    private final List<Holder<?>> holders;
    private final TagsApart.Names names;
    private final AtomicBoolean valid=new AtomicBoolean(true);
    private final Optional<TagKey<?>> tag=Optional.of(ItemTags.PLANKS);
    private final boolean before;

    public NativeTagEncodingChecks(RegistryAccess source) {
        this.source=source;
        Registry<Item> registry=source.lookupOrThrow(Registries.ITEM);
        holders=NativeTagValues.canonical(ItemTags.PLANKS,registry,registry.getOrThrow(ItemTags.PLANKS).stream().toList());
        target=new RegistryAccess.ImmutableRegistryAccess(List.of(registry));
        set=newNamed(registry,ItemTags.PLANKS);
        ((HolderSetNamedAccessor)set).oleland$bind(holders);
        names=new TagsApart.Names(source,valid::get);
        TagsApart.publish(target,names);
        names.remember(set,ItemTags.PLANKS,holders);
        before=TagsApart.asTheClientCanRead(target,set,tag).equals(tag);
    }

    /** Use the real native Named constructor, not the intentionally unreadable emptyNamed sentinel. */
    @SuppressWarnings("unchecked")
    private static <T> HolderSet.Named<T> newNamed(HolderOwner<T> owner, TagKey<T> key) {
        try {
            var constructor=HolderSet.Named.class.getDeclaredConstructor(HolderOwner.class,TagKey.class);
            constructor.setAccessible(true);
            return (HolderSet.Named<T>)constructor.newInstance(owner,key);
        } catch(ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot construct actual private native Named control",failure);
        }
    }

    public boolean namedBefore() {return before;}

    private static boolean rejected(Runnable action) {
        try {action.run();return false;} catch(IllegalStateException expected){return true;}
    }

    public record Outcome(boolean directAfter,boolean wrongOwner,boolean staleAndRetired,boolean invalidId,boolean sourceUnchanged) {}

    public Outcome afterSourceLacksTag() {
        Registry<Item> registry=source.lookupOrThrow(Registries.ITEM);
        boolean absent=registry.get(ItemTags.PLANKS).isEmpty();
        boolean direct=TagsApart.asTheClientCanRead(target,set,tag).isEmpty();

        // A different, unmanaged target is not granted private encoding; a registered
        // target that did not capture this private set cannot use its holder list.
        RegistryAccess unrelated=new RegistryAccess.ImmutableRegistryAccess(List.of(registry));
        boolean ordinary=TagsApart.asTheClientCanRead(unrelated,set,tag).equals(tag);
        var wrong=new TagsApart.Names(source,()->true);
        TagsApart.publish(unrelated,wrong);
        boolean wrongOwner=ordinary && rejected(()->TagsApart.asTheClientCanRead(unrelated,set,tag));
        wrong.retire();

        valid.set(false);
        boolean stale=rejected(()->TagsApart.asTheClientCanRead(target,set,tag));
        valid.set(true);
        names.retire();
        boolean retired=rejected(()->TagsApart.asTheClientCanRead(target,set,tag));

        // Real throwaway native registry: its item ID map is unlike the live source.
        // Never register into the actual registry. A valid key does not prove a valid wire ID.
        var remapped=new MappedRegistry<Item>(Registries.ITEM,Lifecycle.stable(),false);
        var oak=registry.getOrThrow(Items.OAK_PLANKS.builtInRegistryHolder().unwrapKey().orElseThrow());
        Registry.register(remapped,oak.key(),oak.value());
        remapped.freeze();
        RegistryAccess wrongIds=new RegistryAccess.ImmutableRegistryAccess(List.of(remapped));
        var one=newNamed(registry,ItemTags.PLANKS);
        List<Holder<?>> oneValue=List.of(oak);
        ((HolderSetNamedAccessor)one).oleland$bind(oneValue);
        var shifted=new TagsApart.Names(source,()->true);
        TagsApart.publish(wrongIds,shifted);
        shifted.remember(one,ItemTags.PLANKS,oneValue);
        boolean differentIds=remapped.getId(oak.value())!=registry.getId(oak.value());
        boolean badId=differentIds && rejected(()->TagsApart.asTheClientCanRead(wrongIds,one,tag));
        shifted.retire();

        // Independent target with no matching item registry: an unknown source/target key
        // cannot silently become a guessed ID or empty direct tag.
        RegistryAccess noRegistry=new RegistryAccess.ImmutableRegistryAccess(List.of(BuiltInRegistries.BLOCK));
        var missing=new TagsApart.Names(source,()->true);
        TagsApart.publish(noRegistry,missing);
        missing.remember(one,ItemTags.PLANKS,oneValue);
        boolean unknown=rejected(()->TagsApart.asTheClientCanRead(noRegistry,one,tag));
        missing.retire();

        boolean unchanged=absent && registry.get(ItemTags.PLANKS).isEmpty() && set.stream().toList().equals(holders);
        return new Outcome(direct,wrongOwner,stale&&retired,badId&&unknown,unchanged);
    }
}
