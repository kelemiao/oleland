package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.SandboxServer;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.Carvers;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.carver.ConfiguredWorldCarver;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Makes the test server out to be one that has not got tags the vanilla world is loaded against.
 *
 * <p>Of a server's tags a client knows only what that server said, which takes the place of the tags
 * of the game's registries when it joins. A server may have not got one the vanilla world needs: the
 * first sandbox tried on a real server would not load, for that server has not got
 * {@code minecraft:overworld_carver_replaceables} nor {@code minecraft:nether_carver_replaceables}, and
 * the four vanilla carvers are read against them. The test server has every vanilla tag, so the lack
 * is made here as soon as the client is in the world: the tags of the block registry are bound again
 * as the server said them, without the two. {@code #minecraft:planks} is lacked as well where the
 * scenario asks for it, an item tag that vanilla recipes are read against: the recipes of a sandbox are
 * to be usable although the server has no such tag.
 *
 * <p>From then on every sandbox is loaded as it would be on that server, and what is bound in the
 * game's registries is to stay as it was made here, which is the real server's tags without those.
 */
final class ServerWithoutTags {
    /** The block tags the vanilla carvers are read against. */
    private static final List<TagKey<Block>> BLOCKS = List.of(BlockTags.OVERWORLD_CARVER_REPLACEABLES, BlockTags.NETHER_CARVER_REPLACEABLES);
    /** An item tag that vanilla recipes are read against, the crafting table's among them. */
    private static final List<TagKey<Item>> ITEMS = List.of(ItemTags.PLANKS);
    private static final List<String> LACKING = List.of(BlockTags.OVERWORLD_CARVER_REPLACEABLES.location().toString(),
            BlockTags.NETHER_CARVER_REPLACEABLES.location().toString());
    private static final String PLANKS = ItemTags.PLANKS.location().toString();
    private static final ResourceKey<Recipe<?>> CRAFTING_TABLE = ResourceKey.create(Registries.RECIPE,
            Identifier.withDefaultNamespace("crafting_table"));
    /** What the self-test's data pack puts into {@code #minecraft:planks} on the test server of the {@code soak} scenario. */
    static final ResourceKey<Item> EMERALD_BLOCK = Items.EMERALD_BLOCK.builtInRegistryHolder().unwrapKey().orElseThrow();
    private static final List<ResourceKey<ConfiguredWorldCarver<?>>> CARVERS = List.of(Carvers.CAVE, Carvers.CAVE_EXTRA_UNDERGROUND,
            Carvers.CANYON, Carvers.NETHER_CAVE);

    /** The tags of one registry as they were once the server was made out to lack some. */
    private record Tags(Map<TagKey<?>, HolderSet.Named<?>> sets, Map<TagKey<?>, List<Holder<?>>> contents) {
    }

    private static Tags blockTags;
    /** Null unless the item tag was lacked too, see {@link #make}. */
    private static Tags itemTags;

    private ServerWithoutTags() {
    }

    /** Real native holder object, not registered in the actual native owner; negative control only. */
    private static final class UnregisteredAlias extends Holder.Reference<Item> {
        UnregisteredAlias(ResourceKey<Item> key) {
            super(Type.STAND_ALONE, BuiltInRegistries.ITEM, key, Items.OAK_PLANKS);
        }
    }

    /**
     * Binds the tags of the block registry again as the test server said them, without the two the vanilla
     * carvers are read against, and with {@code planks} the item registry's, without one more. Call once,
     * on the client's thread, in the first tick the client is in the world: a sandbox is first made three
     * seconds after that.
     *
     * @param planks whether {@code #minecraft:planks} is lacked too. It is in the scenario {@code sandbox},
     *               where a sandbox's recipes are read. It is not in {@code soak}: there the test server
     *               reloads while the player is in the sandbox and then names the tag in the recipe book it
     *               sends, and the client has not got the name, for vanilla reads a packet before it has
     *               taken the tags that came before it (run 289). A real server never names a tag it has
     *               not got: a recipe that asks for one is not loaded there.
     */
    @SuppressWarnings("unchecked")
    static void make(SelfTestRun run, boolean planks) {
        if (blockTags != null) {
            return;
        }
        MappedRegistry<Block> blocks = (MappedRegistry<Block>) BuiltInRegistries.BLOCK;
        // The way a client takes a server's tags: every tag set is given what the server said, and those it
        // did not speak of are no longer among the registry's.
        lack(blocks, BLOCKS);
        blockTags = takenDown(blocks);
        if (planks) {
            MappedRegistry<Item> items = (MappedRegistry<Item>) BuiltInRegistries.ITEM;
            var control = new io.github.kelemiao.oleland.sandbox.NativeTagEncodingChecks(
                    net.minecraft.client.Minecraft.getInstance().level.registryAccess());
            run.check("native-tag-encoder-named-while-source-present", control.namedBefore(),
                    "private target keeps the exact readable native source name");
            lack(items, ITEMS);
            itemTags = takenDown(items);
            var result = control.afterSourceLacksTag();
            run.check("native-tag-encoder-direct-after-source-removes-name", result.directAfter() && result.sourceUnchanged(),
                    "same private native tag, actual source name absent, legal holder list untouched");
            run.check("native-tag-encoder-owner-epoch-id-rejections",
                    result.wrongOwner() && result.staleAndRetired() && result.invalidId(),
                    "other target not granted, stale and retired rejected, unknown and mismatched real native IDs refused");
        }
        List<String> still = new ArrayList<>();
        BLOCKS.forEach(tag -> {
            if (blocks.get(tag).isPresent()) {
                still.add(tag.location().toString());
            }
        });
        ITEMS.forEach(tag -> {
            if (itemTags != null && BuiltInRegistries.ITEM.get(tag).isPresent()) {
                still.add(tag.location().toString());
            }
        });
        run.check("server-lacks-the-tags", still.isEmpty(), still.isEmpty()
                ? "the block registry has " + blockTags.sets().size() + " tags" + (itemTags == null ? "" : ", the item registry "
                        + itemTags.sets().size()) + ", none of them " + String.join(", ", lacking())
                : "still among them: " + still);
    }

    /**
     * Checks that the block and item registries have just the tags they had once the server was made out
     * to lack some, each the same set with the same contents, and that those are still not there: a
     * sandbox's world is loaded with tags of its own, and none of them is to be written into the registries.
     */
    static void stillLacking(SelfTestRun run, String name) {
        if (blockTags == null) {
            return;
        }
        List<String> wrong = new ArrayList<>();
        wrong.addAll(differences("block", (MappedRegistry<Block>) BuiltInRegistries.BLOCK, blockTags));
        if (itemTags != null) {
            wrong.addAll(differences("item", (MappedRegistry<Item>) BuiltInRegistries.ITEM, itemTags));
        }
        run.check(name, wrong.isEmpty(), wrong.isEmpty()
                ? "the block and item registries have the tags the server said, without " + String.join(", ", lacking())
                : String.join("; ", wrong));
    }

    /** Which tags the server was made out to lack, as text. */
    private static List<String> lacking() {
        List<String> lacking = new ArrayList<>(LACKING);
        if (itemTags != null) {
            lacking.add(PLANKS);
        }
        return lacking;
    }

    /**
     * Checks that a sandbox's world has what the vanilla world needs of tags the server has not got: its
     * four vanilla carvers, each read against a tag the server lacks, and a recipe whose planks are asked
     * of a tag the server lacks, which lists every plank there is. Read from the client's thread; nothing
     * in it changes once the sandbox is ready.
     */
    static void hasWhatTheVanillaWorldNeeds(SandboxServer server, SelfTestRun run, String name) {
        if (name.endsWith("when-ready")) {
            var oak = Items.OAK_PLANKS.builtInRegistryHolder();
            var birch = Items.BIRCH_PLANKS.builtInRegistryHolder();
            var original = List.of(birch, oak, birch, oak);
            var unique = io.github.kelemiao.oleland.sandbox.NativeTagValues.canonical(ItemTags.PLANKS, BuiltInRegistries.ITEM, original);
            run.check("native-private-tag-mapped-duplicate-first-order",
                    unique.equals(List.of(birch, oak)) && original.equals(List.of(birch, oak, birch, oak)),
                    "actual registered native holders, first-occurrence order, source input untouched");
            boolean directRejected = false;
            boolean wrongRegistryRejected = false;
            boolean unboundRejected = false;
            boolean aliasRejected = false;
            try {
                io.github.kelemiao.oleland.sandbox.NativeTagValues.canonical(ItemTags.PLANKS, BuiltInRegistries.ITEM,
                        List.of(Holder.direct(Items.OAK_PLANKS)));
            } catch (IllegalStateException expected) { directRejected = true; }
            try {
                io.github.kelemiao.oleland.sandbox.NativeTagValues.canonical(BlockTags.OVERWORLD_CARVER_REPLACEABLES, BuiltInRegistries.BLOCK,
                        List.of(oak));
            } catch (IllegalStateException expected) { wrongRegistryRejected = true; }
            try {
                io.github.kelemiao.oleland.sandbox.NativeTagValues.canonical(ItemTags.PLANKS, BuiltInRegistries.ITEM,
                        List.of(Holder.Reference.createStandAlone(BuiltInRegistries.ITEM,
                                ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath("oleland_selftest", "unknown_plank")))));
            } catch (IllegalStateException expected) { unboundRejected = true; }
            var unregisteredAlias = new UnregisteredAlias(oak.unwrapKey().orElseThrow());
            try {
                io.github.kelemiao.oleland.sandbox.NativeTagValues.canonical(ItemTags.PLANKS, BuiltInRegistries.ITEM,
                        List.of(oak, unregisteredAlias));
            } catch (IllegalStateException expected) { aliasRejected = true; }
            run.check("native-private-tag-invalid-holder-rejected",
                    directRejected && wrongRegistryRejected && unboundRejected
                            && unregisteredAlias.isBound() && unregisteredAlias != oak && aliasRejected,
                    "unkeyed direct, foreign registry, unknown unbound key, and bound non-owner alias all rejected");
        }

        List<String> missing = new ArrayList<>();
        for (ResourceKey<ConfiguredWorldCarver<?>> carver : CARVERS) {
            if (server.registryAccess().lookupOrThrow(Registries.CONFIGURED_CARVER).get(carver).isEmpty()) {
                missing.add(carver.identifier().toString());
            }
        }
        List<String> trouble = new ArrayList<>();
        int planks = -1;
        Optional<RecipeHolder<?>> recipe = server.getRecipeManager().byKey(CRAFTING_TABLE);
        if (recipe.isEmpty() || !(recipe.get().value() instanceof ShapedRecipe shaped)) {
            trouble.add("the crafting table is " + (recipe.isEmpty() ? "no recipe of the sandbox" : recipe.get().value()));
        } else {
            List<String> ingredients = new ArrayList<>();
            for (Optional<Ingredient> ingredient : shaped.getIngredients()) {
                if (ingredient.isEmpty()) {
                    ingredients.add("nothing");
                    continue;
                }
                try {
                    List<Holder<Item>> items = ingredient.get().items().toList();
                    ingredients.add(items.size() + " items");
                    planks = Math.max(planks, items.size());
                    if (!items.contains(BuiltInRegistries.ITEM.wrapAsHolder(Items.OAK_PLANKS))) {
                        trouble.add("oak planks are not among them");
                    }
                } catch (IllegalStateException unbound) {
                    ingredients.add(unbound.toString());
                    trouble.add("the planks of the crafting table's recipe could not be read: " + unbound);
                }
            }
            if (!trouble.isEmpty()) {
                trouble.add("its ingredients hold " + String.join(", ", ingredients));
            }
        }
        Set<ResourceKey<Item>> expectedPlankKeys = BuiltInRegistries.ITEM.registryKeySet().stream()
                .filter(key -> key.identifier().getNamespace().equals(Identifier.DEFAULT_NAMESPACE)
                        && key.identifier().getPath().endsWith("planks"))
                .collect(Collectors.toSet());
        int everyPlank = expectedPlankKeys.size();
        boolean exactKeys = planks >= 0 && planksOfTheCraftingTable(server).equals(expectedPlankKeys);
        run.note("native crafting-table plank keys: expected=" + expectedPlankKeys.stream()
                .map(key -> key.identifier().toString()).sorted().toList()
                + ", actual=" + (planks < 0 ? "unread" : planksOfTheCraftingTable(server).stream()
                .map(key -> key.identifier().toString()).sorted().toList()));
        for (String carver : missing) {
            trouble.add("the sandbox's world has no carver " + carver);
        }
        run.check(name, missing.isEmpty() && planks == everyPlank && exactKeys && trouble.isEmpty(), (missing.isEmpty() ? "the sandbox's world has its four vanilla carvers"
                : "carvers missing: " + missing) + "; the crafting table's recipe asks for planks of a tag the server has not got, and they are "
                + (planks < 0 ? "not to be read" : planks) + ", of " + everyPlank + " there are" + (trouble.isEmpty() ? "" : "; " + String.join("; ", trouble)));
    }

    /** What the game's registry has in {@code #minecraft:planks}: what the real server said of it. */
    static Set<ResourceKey<Item>> theServersPlanks() {
        return BuiltInRegistries.ITEM.getOrThrow(ItemTags.PLANKS).stream().map(holder -> holder.unwrapKey().orElseThrow()).collect(Collectors.toSet());
    }

    /** The items the first ingredient of the crafting table's recipe asks for in {@code server}'s world; what cannot be read is thrown. */
    static Set<ResourceKey<Item>> planksOfTheCraftingTable(MinecraftServer server) {
        Optional<? extends RecipeHolder<?>> recipe = server.getRecipeManager().byKey(CRAFTING_TABLE);
        if (recipe.isEmpty() || !(recipe.get().value() instanceof ShapedRecipe shaped) || shaped.getIngredients().isEmpty()
                || shaped.getIngredients().get(0).isEmpty()) {
            throw new IllegalStateException("the crafting table is " + (recipe.isEmpty() ? "no recipe of the sandbox" : recipe.get().value()));
        }
        return shaped.getIngredients().get(0).get().items().map(holder -> holder.unwrapKey().orElseThrow()).collect(Collectors.toSet());
    }

    /** Binds the registry's tags again as they are, without {@code lacking}. */
    private static <T> void lack(MappedRegistry<T> registry, List<TagKey<T>> lacking) {
        Map<TagKey<T>, List<Holder<T>>> kept = new HashMap<>();
        registry.getTags().forEach(set -> {
            if (!lacking.contains(set.key())) {
                kept.put(set.key(), set.stream().toList());
            }
        });
        registry.prepareTagReload(new TagLoader.LoadResult<>(registry.key(), kept)).apply();
    }

    private static Tags takenDown(MappedRegistry<?> registry) {
        Map<TagKey<?>, HolderSet.Named<?>> sets = new HashMap<>();
        Map<TagKey<?>, List<Holder<?>>> contents = new HashMap<>();
        registry.getTags().forEach(set -> {
            sets.put(set.key(), set);
            contents.put(set.key(), holders(set));
        });
        return new Tags(Map.copyOf(sets), Map.copyOf(contents));
    }

    /** What the set holds, or {@code null} if it is not bound and says so. */
    private static List<Holder<?>> holders(HolderSet.Named<?> set) {
        List<Holder<?>> holders = new ArrayList<>();
        try {
            set.forEach(holders::add);
        } catch (IllegalStateException unbound) {
            return null;
        }
        return List.copyOf(holders);
    }

    /** How the registry's tags differ from {@code before}. */
    private static List<String> differences(String of, MappedRegistry<?> registry, Tags before) {
        List<String> wrong = new ArrayList<>();
        List<String> now = new ArrayList<>();
        registry.getTags().forEach(set -> {
            String tag = set.key().location().toString();
            now.add(tag);
            HolderSet.Named<?> was = before.sets().get(set.key());
            if (was == null) {
                wrong.add("the " + of + " registry has " + tag + (lacking().contains(tag) ? ", which the server has not got" : ", which it had not"));
            } else if (was != set) {
                wrong.add("the " + of + " tag " + tag + " is another set now");
            } else if (!before.contents().get(set.key()).equals(holders(set))) {
                wrong.add("the " + of + " tag " + tag + " held " + before.contents().get(set.key()).size() + " and holds something else now");
            }
        });
        for (TagKey<?> tag : before.sets().keySet()) {
            if (!now.contains(tag.location().toString())) {
                wrong.add("the " + of + " registry has no tag " + tag.location() + " any more");
            }
        }
        return wrong;
    }
}
