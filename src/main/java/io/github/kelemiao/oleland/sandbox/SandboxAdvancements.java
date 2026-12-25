package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.mixin.session.ClientAdvancementsAccessor;
import io.github.kelemiao.oleland.mixin.session.PlayerAdvancementsAccessor;
import io.netty.buffer.Unpooled;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.advancements.AdvancementNode;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.client.multiplayer.ClientAdvancements;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundUpdateAdvancementsPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/** The real listener keeps its own tree. The local listener owns the disposable UI copy. */
final class SandboxAdvancements {
    private SandboxAdvancements() {}

    static Map<Identifier, AdvancementProgress> snapshot(ClientAdvancements source) {
        Map<Identifier, AdvancementProgress> result = new HashMap<>();
        var progress = ((ClientAdvancementsAccessor) source).oleland$progress();
        for (AdvancementNode node : source.getTree().nodes()) {
            var value = progress.get(node.holder());
            if (value != null && value.hasProgress()) result.put(node.holder().id(), copy(value));
        }
        return result;
    }

    // ClientAdvancements.update mutates the received progress. Copy criteria and their
    // original completion dates before crossing either a session or a thread boundary.
    private static AdvancementProgress copy(AdvancementProgress value) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            value.serializeToNetwork(buf);
            return AdvancementProgress.fromNetwork(buf);
        } finally {
            buf.release();
        }
    }

    static Map<Identifier, AdvancementProgress> copyChanges(ClientboundUpdateAdvancementsPacket packet) {
        Map<Identifier, AdvancementProgress> result = new HashMap<>();
        packet.getProgress().forEach((id, value) -> result.put(id, copy(value)));
        return result;
    }

    static void open(ClientAdvancements source, ClientAdvancements view) {
        view.update(new ClientboundUpdateAdvancementsPacket(true,
                source.getTree().nodes().stream().map(AdvancementNode::holder).toList(),
                Set.of(), snapshot(source), false));
    }

    static void update(ClientAdvancements view, ClientboundUpdateAdvancementsPacket packet, boolean remote) {
        var added = packet.getAdded().stream()
                .filter(holder -> view.get(holder.id()) == null || packet.getRemoved().contains(holder.id())).toList();
        Map<Identifier, AdvancementProgress> progress = new HashMap<>();
        packet.getProgress().forEach((id, value) -> {
            var next = copy(value);
            if (remote && view.get(id) != null) {
                var local = ((ClientAdvancementsAccessor) view).oleland$progress().get(view.get(id));
                if (local != null) local.getCompletedCriteria().forEach(next::grantProgress);
            }
            progress.put(id, next);
        });
        view.update(new ClientboundUpdateAdvancementsPacket(false, added, packet.getRemoved(),
                progress, !remote && packet.shouldShowAdvancements()));
    }

    // Never use award() to import an existing unlock: it executes rewards and commands.
    static void inherit(SandboxServer server, ServerPlayer player, Map<Identifier, AdvancementProgress> values) {
        var ledger = player.getAdvancements();
        var access = (PlayerAdvancementsAccessor) ledger;
        values.forEach((id, source) -> {
            var holder = server.getAdvancements().get(id);
            if (holder == null) return;
            var local = ledger.getOrStartProgress(holder);
            boolean changed = false;
            for (String criterion : source.getCompletedCriteria()) {
                if (local.grantProgress(criterion)) changed = true;
            }
            if (changed) {
                access.oleland$unregister(holder);
                access.oleland$changed().add(holder);
                access.oleland$visibility(holder);
            }
        });
        ledger.flushDirty(player, false);
    }
}
