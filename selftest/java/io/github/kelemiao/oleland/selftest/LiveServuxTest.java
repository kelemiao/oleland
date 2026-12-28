package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.kernel.InputEvidence;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ComparatorBlockEntity;
import net.minecraft.world.phys.AABB;

import java.util.HashSet;
import java.util.Set;

/** Disposable loopback Fabric server, Servux, and the stone103 test structure. No synthetic replies. */
final class LiveServuxTest implements Stage {
    private static final BlockPos MACHINE = new BlockPos(-6, -18, -10);
    private static final BlockPos CHEST = new BlockPos(2004, -60, -10);
    private final Set<Integer> upstream = new HashSet<>();
    private final Set<Integer> local = new HashSet<>();
    private int tick, entered, sent, left, blocksBefore;
    private boolean requested;
    private volatile boolean measuring, landing;
    private volatile int machineTicks, newTnt, lastTnt, maxGap, stuck, reads, wrong;

    @Override public String name() { return "realservux/stone103"; }
    @Override public long timeoutMillis() { return 120_000; }

    private void observe() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!measuring) return;
            var session = SandboxSession.current();
            if (session == null || session.server() != server || !session.inCharge()) return;
            var level = session.server().sandboxLevel();
            if (!landing) {
                if (machineTicks >= 240) return;
                int now = machineTicks + 1;
                for (var tnt : level.getEntitiesOfClass(PrimedTnt.class, new AABB(MACHINE).inflate(28))) {
                    if (tnt.getFuse() < 50 && tnt.getY() >= -19.01) stuck++;
                    if (local.add(tnt.getId())) {
                        maxGap = Math.max(maxGap, now - lastTnt);
                        lastTnt = now;
                        newTnt++;
                    }
                }
                machineTicks = now;
            } else if (reads < 50 && level.hasChunkAt(CHEST)) {
                if (!(level.getBlockEntity(CHEST) instanceof ChestBlockEntity chest)
                        || !(level.getBlockEntity(CHEST.west()) instanceof ComparatorBlockEntity comparator)
                        || !chest.getItem(0).is(Items.DIAMOND) || chest.getItem(0).getCount() != 64
                        || comparator.getOutputSignal() != 1) wrong++;
                reads++;
            }
        });
    }

    @Override public Stage tick(Minecraft mc, SelfTestRun run) {
        JoinWorld.requireInWorld(mc, run);
        tick++;
        var listener = mc.player.connection;
        if (tick == 1) {
            OlelandConfig.setSyncRealWorldChanges(true);
            OlelandConfig.setSyncServerCommands(true);
            observe();
            listener.sendCommand("tp @s -6 -60 -10");
        }
        if (tick == 32) listener.sendCommand("place template oleland:stone103 -16 -35 -20 none none 1 0 strict");
        if (tick == 36) listener.sendCommand("forceload add 2002 -10");
        if (tick == 52) listener.sendCommand("setblock 2004 -60 -10 minecraft:chest");
        if (tick == 57) listener.sendCommand("setblock 2003 -60 -10 minecraft:comparator[facing=east]");
        if (tick == 61) listener.sendCommand("item replace block 2004 -60 -10 container.0 with minecraft:diamond 64");
        if (tick == 68) listener.sendCommand("setblock -5 -15 -11 minecraft:lever[face=wall,facing=west,powered=false]");

        var session = SandboxSession.current();
        boolean active = session != null && session.inCharge();
        if (!requested) {
            for (var entity : mc.level.entitiesForRendering()) {
                if (entity instanceof PrimedTnt tnt && tnt.distanceToSqr(MACHINE.getCenter()) < 800) upstream.add(tnt.getId());
            }
            if (tick >= 117 && upstream.size() >= 3 && SandboxSession.parked() != null && SandboxSession.parked().isReady()) {
                requested = true;
                run.check("stone-enter", SandboxManager.enter(), "upstream TNT=" + upstream.size());
            }
        }
        if (active && entered == 0) {
            entered = tick;
            measuring = true;
        }
        if (tick > 450 && entered == 0) run.check("running-before-entry", false, "upstream TNT=" + upstream.size());
        if (entered == 0) return this;
        if (left != 0) {
            if (!active && tick - left > 20) {
                run.check("back-at-real-landing", mc.player.getX() > 1990 && mc.getConnection().getConnection().isConnected(),
                        "x=" + mc.player.getX());
                return null;
            }
            return this;
        }
        if (!active) run.check("still-active", false, "unexpected exit at " + tick);
        if (machineTicks >= 240 && sent == 0) {
            var status = session.inFull();
            blocksBefore = status.toldOfBlocks();
            run.check("actual-servux", blocksBefore > 200 && status.askedOfBlocks() == blocksBefore
                    && status.unanswered() == 0 && status.waiting() == 0, status.toString());
            run.check("stone-running", stuck == 0 && newTnt >= 14 && maxGap <= 32 && machineTicks - lastTnt <= 32,
                    "sandbox ticks=" + machineTicks + " TNT ids=" + newTnt + " longest gap=" + maxGap
                            + " tail=" + (machineTicks - lastTnt) + " stalled=" + stuck);
            sent = tick;
            listener.sendCommand("tp @s 2002 -60 -10");
        }
        if (sent != 0 && mc.player.getX() > 1990) landing = true;
        if (sent != 0 && (reads >= 50 || tick - sent > 400)) {
            measuring = false;
            var status = session.inFull();
            var inputs = session.kernelStatus().inputs();
            var chest = session.blockEvidence(CHEST);
            run.check("real-servux-input-sources", inputs != null && inputs.scope().terrain() == InputEvidence.Terrain.CLIENT
                            && inputs.laterChunks() > 0 && inputs.blocks().accepted() == status.toldOfBlocks()
                            && inputs.blocks().unresolved() == 0 && inputs.blocks().replayFailed() == 0
                            && inputs.entities().accepted() == status.toldOfEntities()
                            && inputs.entities().accepted() + inputs.entities().removed() + inputs.entities().noData()
                                    == status.askedOfEntities()
                            && (chest == InputEvidence.Outcome.APPLIED || chest == InputEvidence.Outcome.UNCHANGED),
                    "landing chest=" + chest + ", " + inputs);
            run.check("real-servux-teleport", reads == 50 && wrong == 0 && session.teleportFollowedWhenTold()
                            && status.toldOfBlocks() >= blocksBefore + 2 && status.toldOfBlocks() == status.askedOfBlocks()
                            && status.waiting() == 0 && status.unanswered() == 0,
                    "reads=" + reads + " wrong=" + wrong + " lag=" + session.teleportFollowDelayMillis() + "ms " + status);
            SandboxManager.requestReturn();
            left = tick;
        }
        return this;
    }
}
