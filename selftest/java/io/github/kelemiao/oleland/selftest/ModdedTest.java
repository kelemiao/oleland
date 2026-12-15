package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Scenario "modded": a player on a modded client (with NotEnoughBandwidth and whatever else is in
 * the copy) acts inside the sandbox and stays in it past the real server's keep-alive timeout.
 *
 * <p>NEB wraps the client's play packets into compressed aggregation payloads per connection and keeps
 * one zstd stream and one chunk cache per game. A sandbox made ready beside the real connection has
 * to leave the real stream alone, the real server has to keep hearing the frozen body, what the
 * player breaks in the sandbox has to reach only the sandbox's server, and after leaving the real
 * connection has to go on. Like {@code release} and {@code heavy}, this joins the server itself.
 */
final class ModdedTest implements Stage {
    private static final int GAME_READY_TICKS = 40;
    private static final int CHUNKS_QUIET_TICKS = 60;
    private static final int SETTLE_AT_MOST_TICKS = 20 * 20;
    private static final int READY_WAIT_TICKS = 30 * 20;
    private static final int ENTER_WAIT_TICKS = 10 * 20;
    private static final int BREAK_WAIT_TICKS = 40;
    /** Past the real server's 15 s keep-alive interval plus its 15 s timeout. */
    private static final int STAY_TICKS = 40 * 20;
    private static final int LEAVE_WAIT_TICKS = 10 * 20;
    private static final int BACK_TICKS = 60;

    private enum Part {
        JOIN, WORLD, SETTLE, GIVE, WAIT_READY, ENTER, BREAK, STAY, LEAVING, BACK
    }

    private Part part = Part.JOIN;
    private int ticks;
    private String address = "";
    private int loadedChunks = -1;
    private int chunksQuiet;
    private BlockPos target;
    private BlockState before;
    private int idleBefore;
    private int receivedBefore;
    private long dayTimeWhenBack;
    private String startNotes = "";

    @Override
    public String name() {
        return "modded/" + part;
    }

    @Override
    public long timeoutMillis() {
        return 300_000L;
    }

    @Override
    public Stage tick(Minecraft mc, SelfTestRun run) {
        ticks++;
        switch (part) {
            case JOIN -> {
                if (mc.level == null && mc.player == null && mc.getOverlay() == null && mc.screen != null && ticks >= GAME_READY_TICKS) {
                    address = run.address();
                    run.note("joining " + address + " in a game with " + FabricLoader.getInstance().getAllMods().size()
                            + " mods; NEB loaded=" + FabricLoader.getInstance().isModLoaded("neb-fabric"));
                    ConnectScreen.startConnecting(mc.screen, mc, ServerAddress.parseString(address),
                            new ServerData("Oleland modded test", address, ServerData.Type.OTHER), false, null);
                    go(Part.WORLD);
                }
            }
            case WORLD -> {
                if (mc.player != null && mc.level != null) {
                    go(Part.SETTLE);
                } else if (mc.screen instanceof DisconnectedScreen screen) {
                    run.check("connect", false, "disconnected: " + JoinWorld.disconnectReason(screen));
                }
            }
            case SETTLE -> {
                JoinWorld.requireInWorld(mc, run);
                int loaded = mc.level.getChunkSource().getLoadedChunksCount();
                chunksQuiet = loaded == loadedChunks ? chunksQuiet + 1 : 0;
                loadedChunks = loaded;
                if (chunksQuiet >= CHUNKS_QUIET_TICKS || ticks >= SETTLE_AT_MOST_TICKS) {
                    target = groundNear(mc);
                    before = mc.level.getBlockState(target);
                    run.note("world settled with " + loaded + " chunks; a block to break in the sandbox at " + target.toShortString() + " is " + before);
                    run.check("a-block-to-break", !before.isAir(), "the block at " + target.toShortString() + " is " + before);
                    // The gear a player brings from a server with components: a sword with vanilla and a
                    // server-only enchantment (the sandbox's registry has no oleland:frostbite, but has
                    // sharpness), and a shulker box holding a sword with both (its container codec names
                    // its item stacks, and one of them has that league enchantment again).
                    mc.getConnection().sendCommand("clear @s");
                    mc.getConnection().sendCommand("give @s minecraft:netherite_sword[minecraft:enchantments={\"minecraft:sharpness\":5,\"oleland:frostbite\":2}]");
                    mc.getConnection().sendCommand("give @s minecraft:lime_shulker_box[minecraft:container=[{slot:0,item:{id:\"minecraft:netherite_sword\",count:1,components:{\"minecraft:enchantments\":{\"minecraft:sharpness\":3,\"oleland:frostbite\":1}}}}]]");
                    go(Part.GIVE);
                }
            }
            case GIVE -> {
                JoinWorld.requireInWorld(mc, run);
                boolean sword = false;
                boolean box = false;
                for (int slot = 0; slot < mc.player.getInventory().getContainerSize(); slot++) {
                    ItemStack stack = mc.player.getInventory().getItem(slot);
                    if (stack.is(Items.NETHERITE_SWORD) && hasEnchantment(stack, "minecraft:sharpness", 5)
                            && hasEnchantment(stack, "oleland:frostbite", 2)) {
                        sword = true;
                    }
                    if (stack.is(Items.LIME_SHULKER_BOX)) {
                        ItemContainerContents contents = stack.get(DataComponents.CONTAINER);
                        if (contents != null) {
                            for (ItemStack inside : contents.nonEmptyItems()) {
                                if (inside.is(Items.NETHERITE_SWORD) && hasEnchantment(inside, "minecraft:sharpness", 3)
                                        && hasEnchantment(inside, "oleland:frostbite", 1)) {
                                    box = true;
                                }
                            }
                        }
                    }
                }
                if (sword && box) {
                    // A sword has a Tool component that cannot break blocks in creative (vanilla checks it
                    // on both sides), and the sword landed in the selected first slot. Take an empty slot
                    // in hand before entering, as a player would, so breaking by hand is not refused.
                    for (int slot = 0; slot < 9; slot++) {
                        if (mc.player.getInventory().getItem(slot).isEmpty()) {
                            mc.player.getInventory().setSelectedSlot(slot);
                            mc.getConnection().send(new ServerboundSetCarriedItemPacket(slot));
                            break;
                        }
                    }
                    run.note("the player has an enchanted netherite sword and a lime shulker box on the real server,"
                            + " holding slot " + mc.player.getInventory().getSelectedSlot());
                    go(Part.WAIT_READY);
                } else if (ticks > 100) {
                    run.check("given-gear-arrives", false, "the given gear did not arrive: sword=" + sword + ", box=" + box);
                }
            }
            case WAIT_READY -> {
                JoinWorld.requireInWorld(mc, run);
                SandboxSession ready = SandboxSession.parked();
                if (ready != null && ready.isReady()) {
                    run.check("sandbox-made-ready", true, "one has been made ready " + ticks + " ticks after the world settled");
                    go(Part.ENTER);
                } else if (ticks > READY_WAIT_TICKS) {
                    run.check("sandbox-made-ready", false, "no sandbox was made ready in " + ticks + " ticks: "
                            + (ready == null ? "none is being made" : "one is, and its server is " + (ready.server() == null ? "not started yet" : "started"))
                            + "; " + SandboxSession.lastFailure());
                }
            }
            case ENTER -> {
                JoinWorld.requireInWorld(mc, run);
                if (ticks == 1) {
                    run.check("sandbox-asked-for", SandboxManager.enter() || SandboxManager.isEntryWaiting(),
                            "asked for the failure noted: " + SandboxSession.lastFailure());
                }
                if (SandboxManager.state() == SandboxManager.State.ACTIVE) {
                    SandboxSession open = SandboxSession.current();
                    idleBefore = open == null ? 0 : open.idleMovesToTheRealServer();
                    receivedBefore = open == null ? 0 : open.deferredReceived();
                    run.check("sandbox-opens", true, "the sandbox is in charge " + ticks + " ticks after the key, in charge "
                            + (open == null ? "?" : open.inChargeAfterMillis() + " ms") + " after it");
                    if (open != null && open.server() != null && !open.server().getPlayerList().getPlayers().isEmpty()) {
                        ServerPlayer carriedBy = open.server().getPlayerList().getPlayers().get(0);
                        ItemStack carried = null;
                        ItemStack box = null;
                        for (ItemStack stack : carriedBy.getInventory().getNonEquipmentItems()) {
                            if (stack.is(Items.NETHERITE_SWORD)) {
                                carried = stack;
                            }
                            if (stack.is(Items.LIME_SHULKER_BOX)) {
                                box = stack;
                            }
                        }
                        boolean enchanted = carried != null && hasEnchantment(carried, "minecraft:sharpness", 5)
                                && !hasEnchantment(carried, "oleland:frostbite", 2);
                        boolean contentKept = false;
                        if (box != null) {
                            ItemContainerContents contents = box.get(DataComponents.CONTAINER);
                            if (contents != null) {
                                for (ItemStack inside : contents.nonEmptyItems()) {
                                    if (inside.is(Items.NETHERITE_SWORD) && hasEnchantment(inside, "minecraft:sharpness", 3)) {
                                        contentKept = true;
                                    }
                                }
                            }
                        }
                        run.check("gears-components-cross", enchanted && contentKept, "the sandbox's player carries "
                                + (carried == null ? "no netherite sword" : carried + " with enchantments="
                                + carried.get(DataComponents.ENCHANTMENTS)) + ", and its shulker box holds "
                                + (contentKept ? "the sword with its sharpness kept" : "nothing recognizable (" + box + ")"));
                    }
                    go(Part.BREAK);
                } else if (SandboxManager.state() == SandboxManager.State.IDLE && ticks > 5) {
                    run.check("sandbox-opens", false, "the sandbox was not entered: " + SandboxSession.lastFailure());
                } else if (ticks > ENTER_WAIT_TICKS) {
                    run.check("sandbox-opens", false, "still not in the sandbox after " + ticks + " ticks: " + SandboxSession.lastFailure());
                }
            }
            case BREAK -> {
                JoinWorld.requireInWorld(mc, run);
                if (ticks == 1) {
                    boolean started = false;
                    if (mc.getConnection().getConnection().isConnected()) {
                        started = mc.gameMode.startDestroyBlock(target, Direction.UP);
                    }
                    startNotes = "started=" + started + ", connected=" + mc.getConnection().getConnection().isConnected()
                            + ", selected=" + mc.player.getInventory().getSelectedSlot()
                            + ", hand=" + mc.player.getMainHandItem()
                            + ", localMode=" + mc.gameMode.getPlayerMode()
                            + ", instabuild=" + mc.player.getAbilities().instabuild;
                } else if (!mc.level.getBlockState(target).isAir()) {
                    mc.gameMode.continueDestroyBlock(target, Direction.UP);
                }
                if (ticks >= 1) {
                    SandboxSession open = SandboxSession.current();
                    SandboxServer server = open == null ? null : open.server();
                    ServerLevel level = server == null ? null : server.sandboxLevel();
                    boolean clientAir = mc.level.getBlockState(target).isAir();
                    boolean sandboxAir = level != null && level.getBlockState(target).isAir();
                    if (clientAir && sandboxAir) {
                        run.check("break-reaches-the-sandbox", true, "the block at " + target.toShortString()
                                + " is air on the screen and in the sandbox's server");
                        go(Part.STAY);
                    } else if (ticks > BREAK_WAIT_TICKS) {
                        run.check("break-reaches-the-sandbox", false, "after breaking the block at " + target.toShortString()
                                + " by hand: screen air=" + clientAir + ", sandbox server air=" + sandboxAir
                                + ", screen=" + mc.level.getBlockState(target) + ", sandbox=" + (level == null ? "no level" : level.getBlockState(target))
                                + ", mode=" + mc.gameMode.getPlayerMode() + ", abilities.instabuild=" + mc.player.getAbilities().instabuild
                                + ", destroying=" + mc.gameMode.isDestroying() + "; " + startNotes
                                + "; sandbox player gameMode=" + (server == null || server.getPlayerList().getPlayers().isEmpty() ? "none"
                                        : server.getPlayerList().getPlayers().get(0).gameMode.getGameModeForPlayer()
                                        + " selected=" + server.getPlayerList().getPlayers().get(0).getInventory().getSelectedSlot()
                                        + " hand=" + server.getPlayerList().getPlayers().get(0).getMainHandItem()));
                    }
                }
            }
            case STAY -> {
                JoinWorld.requireInWorld(mc, run);
                if (!mc.getConnection().getConnection().isConnected()) {
                    run.check("real-server-stays-connected", false, "the real connection closed " + ticks + " ticks into the stay");
                }
                if (ticks >= STAY_TICKS) {
                    SandboxSession open = SandboxSession.current();
                    int idleNow = open == null ? -1 : open.idleMovesToTheRealServer();
                    run.check("real-server-stays-connected", true, "the real connection is still open after " + STAY_TICKS
                            + " ticks in the sandbox (" + STAY_TICKS / 20 + " s)");
                    run.check("body-still-heard", idleNow >= idleBefore + 2, "the real server was told the body still stands "
                            + (idleNow - idleBefore) + " time(s) during the stay");
                    int receivedNow = open == null ? 0 : open.deferredReceived();
                    run.check("real-updates-kept", receivedNow > receivedBefore, "the real server sent "
                            + (receivedNow - receivedBefore) + " packet(s) while the sandbox was in charge, kept to hand over on leaving");
                    run.check("still-in-the-sandbox", SandboxManager.state() == SandboxManager.State.ACTIVE
                                    && open != null && open.inCharge() && mc.screen == null,
                            "the sandbox is still in charge after " + STAY_TICKS + " ticks; screen=" + mc.screen
                                    + ", state=" + SandboxManager.state());
                    SandboxManager.requestReturn();
                    go(Part.LEAVING);
                }
            }
            case LEAVING -> {
                JoinWorld.requireInWorld(mc, run);
                if (SandboxManager.state() == SandboxManager.State.IDLE && SandboxSession.current() == null) {
                    go(Part.BACK);
                } else if (ticks > LEAVE_WAIT_TICKS) {
                    run.check("sandbox-left", false, "still in the sandbox " + ticks + " ticks after leaving was asked for: "
                            + SandboxManager.state() + " / " + SandboxSession.lastFailure());
                }
            }
            case BACK -> {
                JoinWorld.requireInWorld(mc, run);
                if (ticks == 1) {
                    dayTimeWhenBack = mc.level.getDayTime();
                    run.check("sandbox-change-undone", mc.level.getBlockState(target).equals(before),
                            "after leaving, the block at " + target.toShortString() + " is " + mc.level.getBlockState(target)
                                    + " again (was " + before + " before the sandbox)");
                }
                if (ticks >= BACK_TICKS) {
                    long gone = mc.level.getDayTime() - dayTimeWhenBack;
                    run.check("real-world-goes-on", gone >= BACK_TICKS / 2 && mc.getConnection().getConnection().isConnected(),
                            "the day time on the screen went on by " + gone + " in " + ticks + " ticks after the last return; "
                                    + (mc.getConnection().getConnection().isConnected() ? "connected" : "not connected"));
                    run.note("modded run done; failure noted: " + SandboxSession.lastFailure());
                    return null;
                }
            }
        }
        return this;
    }

    private static boolean hasEnchantment(ItemStack stack, String id, int level) {
        ItemEnchantments enchantments = stack.get(DataComponents.ENCHANTMENTS);
        if (enchantments == null) {
            return false;
        }
        for (var entry : enchantments.entrySet()) {
            var key = entry.getKey().unwrapKey();
            if (key.isPresent() && key.get().identifier().toString().equals(id) && entry.getIntValue() == level) {
                return true;
            }
        }
        return false;
    }

    /** A solid block on the floor two blocks east of the player, where breaking it changes nothing around. */
    private static BlockPos groundNear(Minecraft mc) {
        BlockPos feet = mc.player.blockPosition();
        for (int distance = 2; distance <= 6; distance++) {
            for (Direction direction : new Direction[]{Direction.EAST, Direction.WEST, Direction.NORTH, Direction.SOUTH}) {
                BlockPos pos = feet.below().relative(direction, distance);
                if (!mc.level.getBlockState(pos).isAir() && mc.level.getBlockState(pos.above()).isAir()) {
                    return pos;
                }
            }
        }
        return feet.below();
    }

    private void go(Part next) {
        part = next;
        ticks = 0;
    }
}
