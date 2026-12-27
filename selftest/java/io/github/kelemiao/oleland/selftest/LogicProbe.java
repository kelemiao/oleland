package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.kernel.ServerLogic;
import io.github.kelemiao.oleland.kernel.ServerLogicHost;
import io.github.kelemiao.oleland.sandbox.SandboxServer;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.server.level.ServerLevel;

/** Registered even during vanilla tests so an accidental opt-in is observable. */
public final class LogicProbe implements ServerLogic {
    private static volatile int attached, closed, before, after;
    private static volatile boolean wrongWorld;

    @Override public Instance attach(ServerLevel level) {
        attached++;
        var server = level.getServer();
        if (!(server instanceof SandboxServer local) || local.sandboxLevel() != level
                || !server.isSameThread() || SandboxSession.ofServer(server) == null) wrongWorld = true;
        return new Instance() {
            @Override public void beforeTick() {
                if (!server.isSameThread() || before != after) wrongWorld = true;
                before++;
            }
            @Override public void afterTick() {
                if (!server.isSameThread() || before != after + 1) wrongWorld = true;
                after++;
            }
            @Override public void close() {
                if (!server.isSameThread()) wrongWorld = true;
                closed++;
            }
        };
    }

    static boolean done() { return attached == closed; }

    static void verify(SelfTestRun run) {
        boolean enabled = "oleland".equals(ServerLogicHost.selected());
        run.check("kernel-logic-selection", !wrongWorld && before == after && closed == attached
                        && (enabled ? attached > 0 && before > 0 : attached == 0),
                "logic=" + ServerLogicHost.selected() + " attach/close=" + attached + "/" + closed
                        + " before/after=" + before + "/" + after);
    }
}
