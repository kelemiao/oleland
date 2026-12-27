package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.mixin.session.ClientAdvancementsAccessor;
import io.github.kelemiao.oleland.mixin.session.PlayerAdvancementsAccessor;
import io.github.kelemiao.oleland.mixin.session.AdvancementProgressAccessor;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.ArrayList;
import java.util.Set;
import net.minecraft.advancements.AdvancementNode;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.client.multiplayer.ClientAdvancements;
import net.minecraft.advancements.CriterionProgress;
import net.minecraft.network.protocol.game.ClientboundUpdateAdvancementsPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/** The real listener keeps its own tree. The local listener owns the disposable UI copy. */
final class SandboxAdvancements {
    SandboxAdvancements(ClientAdvancements source) {
        baseline = source;
    }

    // Only criterion names cross to the server. Never serialize unfinished criteria or dates here.
    static Map<Identifier, List<String>> completed(ClientAdvancements source) {
        var result = new HashMap<Identifier, List<String>>();
        var progress = ((ClientAdvancementsAccessor) source).oleland$progress();
        for (var node : source.getTree().nodes()) {
            var value = progress.get(node.holder());
            if (value != null) collect(result, node.holder().id(), value);
        }
        return result;
    }

    private static void collect(Map<Identifier, List<String>> result, Identifier id, AdvancementProgress value) {
        List<String> done = null;
        for (var entry : ((AdvancementProgressAccessor) value).oleland$criteria().entrySet()) {
            if (!entry.getValue().isDone()) continue;
            if (done == null) done = new ArrayList<>();
            done.add(entry.getKey());
        }
        if (done != null) result.put(id, done);
    }

    private static Map<Identifier, AdvancementProgress> snapshot(ClientAdvancements source) {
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
        AdvancementProgress result = new AdvancementProgress();
        var target = ((AdvancementProgressAccessor) result).oleland$criteria();
        ((AdvancementProgressAccessor) value).oleland$criteria().forEach((name, progress) ->
                target.put(name, progress.isDone() ? new CriterionProgress(progress.getObtained()) : new CriterionProgress()));
        return result;
    }

    static Map<Identifier, List<String>> copyChanges(ClientboundUpdateAdvancementsPacket packet) {
        Map<Identifier, List<String>> result = new HashMap<>();
        packet.getProgress().forEach((id, value) -> collect(result, id, value));
        return result;
    }

    // While this view is hidden the real listener remains the authoritative baseline.
    // Keep only the initial local delta, never rebuild the whole tree on the takeover frame.
    private ClientAdvancements baseline;
    private final List<ClientboundUpdateAdvancementsPacket> pending = new ArrayList<>();

    void local(ClientAdvancements view, ClientboundUpdateAdvancementsPacket packet, boolean entering) {
        if (baseline != null && entering) {
            pending.add(packet);
            return;
        }
        materialize(view);
        update(view, packet, false);
    }

    ClientAdvancements materialize(ClientAdvancements view) {
        ClientAdvancements source = baseline;
        if (source == null) return view;
        baseline = null;
        long start = System.nanoTime();
        view.update(new ClientboundUpdateAdvancementsPacket(true,
                source.getTree().nodes().stream().map(AdvancementNode::holder).toList(),
                Set.of(), snapshot(source), false));
        for (var packet : pending) update(view, packet, false);
        pending.clear();
        io.github.kelemiao.oleland.OlelandClient.LOGGER.info("Sandbox: advancement view ready in {} ms",
                (System.nanoTime() - start) / 1_000_000L);
        return view;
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
    static void inherit(SandboxServer server, ServerPlayer player, Map<Identifier, List<String>> values) {
        var ledger = player.getAdvancements();
        var access = (PlayerAdvancementsAccessor) ledger;
        values.forEach((id, source) -> {
            var holder = server.getAdvancements().get(id);
            if (holder == null) return;
            var local = ledger.getOrStartProgress(holder);
            boolean changed = false;
            for (String criterion : source) {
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
