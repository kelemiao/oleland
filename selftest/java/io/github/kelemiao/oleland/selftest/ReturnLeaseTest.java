package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.network.chat.Component;

/** End-to-end reentrant native rollback, not a test hook in production. The isolated client's
 * real setScreen(null) invokes this mod screen's removed(); the subsequent old body write
 * must not touch the replacement view. The temporary controller is restored in this tick. */
final class ReturnLeaseTest implements Stage {
    private int ticks;
    private io.github.kelemiao.oleland.sandbox.NativeWorkProof nativeWork;
    public String name(){return "dimension/return-lease-native";}
    public long timeoutMillis(){return 180_000;}
    public Stage tick(Minecraft mc,SelfTestRun run) {
        if(++ticks==1) {
            run.check("native-return-reentry-start",SandboxManager.enter(),"requested another real sandbox from the restored vanilla source");
            return this;
        }
        if(ticks>900)throw new AssertionError("new native return fixture did not open: "+SandboxSession.lastFailure());
        var session=SandboxSession.current();
        if(session==null || !session.entryReady() || SandboxManager.state()!=SandboxManager.State.ACTIVE)return this;
        if(nativeWork==null){nativeWork=new io.github.kelemiao.oleland.sandbox.NativeWorkProof(session);return this;}
        if(!nativeWork.result.isDone())return this;
        run.check("native-work-actual-minecraft-server-thread",nativeWork.result.join(),"production queue executed on the native host thread and its actual snapshot generator");
        var original=mc.gameMode;var source=mc.getConnection();var player=mc.player;
        var retiredHost=session.server();
        var localIdentity=new net.minecraft.server.players.NameAndId(mc.getUser().getProfileId(),mc.getUser().getName());
        var replacement=new MultiPlayerGameMode(mc,source);
        var wire=source.getConnection();int slot=player.getInventory().getSelectedSlot();
        var tap=new NativeWireTap(wire);
        var duringReturn=tap.watch(new net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket(slot));
        var afterwards=tap.watch(new net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket(slot));

        final float before=player.getYRot(),marker=16017.25F;int[] callbacks={0};
        var screen=new Screen(Component.literal("isolated reentrant native return")) {
            @Override public void removed() {
                super.removed();callbacks[0]++;
                // Actual native screen reentry while the sandbox is returning, no source permit.
                wire.send(duringReturn);
                mc.gameMode=replacement;player.setYRot(marker);
            }
        };
        try {
            mc.setScreen(screen);
            session.returnToRemote();
            run.check("native-host-retired-permission-refused",
                    retiredHost.getProfilePermissions(localIdentity)==net.minecraft.server.permissions.LevelBasedPermissionSet.ALL,
                    "retired actual native host no longer grants its captured owner or former operator");
            run.check("native-work-retired-queue-refuses-same-host",nativeWork.rejectsAfterRetire(),"no pending work and same physical server cannot be reauthorized");
            run.check("native-return-screen-replaced-controller-mid-restore",callbacks[0]==1&&mc.gameMode==replacement&&mc.getConnection()==source,
                    "real screen callback installed a different native controller on the same source wire");
            run.check("native-return-no-old-pose-after-reentrant-callback",mc.player==player && player.getYRot()==marker && SandboxSession.current()==null,
                    "actual remaining old body pose not applied after ownership loss; native link retired");
            // The old session is gone; normal native gameplay traffic on the source is
            // legal again. Observe actual writes rather than only a routing return value.
            wire.send(afterwards);tap.flush();
            run.check("native-outbound-return-reentry-and-postreturn-wire",
                    tap.writes(wire,duringReturn)==0&&tap.writes(wire,afterwards)==1,
                    "return callback cannot emit stale ordinary source input; after retirement native output works");
        } finally {
            tap.close();
            if(mc.screen==screen)mc.setScreen(null);
            if(mc.getConnection()==source && mc.gameMode==replacement)mc.gameMode=original;
            if(mc.player==player)player.setYRot(before);
        }
        return null;
    }
}
