package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.SandboxSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.players.NameAndId;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Native server thread proof using only synthetic fixture identities. */
final class NativeHostChecks {
    static void detached(SelfTestRun run,SandboxSession session,ClientPacketListener real) {
        run.check("native-detached-exact-original-closed",
                session!=null&&session.entryReady()&&Minecraft.getInstance().getConnection()==real
                        &&session.realListener()==real&&!real.getConnection().isConnected(),
                "actual committed sandbox still displays its exact original, disconnected source");
        // Test the same native host, wrong identity/wire and native op/deop against
        // the still-running *actual* disposable server while its real wire is dead.
        active(run,session,real);
        var mc=Minecraft.getInstance();var original=mc.gameMode;
        var expected=new NameAndId(mc.getUser().getProfileId(),mc.getUser().getName());
        // An actual replacement native controller is insufficient even with the
        // same dead original listener, exact local wire and matching profile.
        mc.gameMode=new net.minecraft.client.multiplayer.MultiPlayerGameMode(mc,real);
        try {
            boolean refused=session.server().submit(()->session.server().getProfilePermissions(expected)
                    ==LevelBasedPermissionSet.ALL).get(5,TimeUnit.SECONDS);
            run.check("native-detached-replaced-view-not-owner",refused,
                    "actual replacement controller cannot acquire old local owner permission");
        } catch(Exception failure){throw new IllegalStateException("Actual detached view permission proof failed",failure);}
        finally{mc.gameMode=original;}
    }
    static void active(SelfTestRun run,SandboxSession session,ClientPacketListener real) {
        var mc=Minecraft.getInstance();
        var expected=new NameAndId(mc.getUser().getProfileId(),mc.getUser().getName());
        int sourceId=mc.player.getId();
        var server=session.server();
        try {
            var facts=server.submit(()->{
                var host=server.getPlayerList().getPlayer(expected.id());
                if(host==null)throw new IllegalStateException("Actual captured host is not registered");
                var profile=new NameAndId(host.getGameProfile());
                var exact=profile.equals(expected)&&host.getId()==sourceId
                        &&server.getProfilePermissions(expected)==LevelBasedPermissionSet.OWNER
                        &&host.permissions()==LevelBasedPermissionSet.OWNER;
                var forgedName=new NameAndId(expected.id(),"WrongSourceProof");
                var forgedId=new NameAndId(new UUID(7130L,998L),expected.name());
                var ordinary=new NameAndId(new UUID(7130L,999L),"OlelandHostProbe");
                var noPromotion=server.getProfilePermissions(ordinary)==LevelBasedPermissionSet.ALL
                        &&server.getProfilePermissions(forgedName)==LevelBasedPermissionSet.ALL
                        &&server.getProfilePermissions(forgedId)==LevelBasedPermissionSet.ALL;
                var refused= !SandboxSession.startThePlayer(server,real.getConnection(),host)
                        &&host.getId()==sourceId
                        &&!SandboxSession.startThePlayer(server,session.sandboxListener().getConnection(),host)
                        &&host.getId()==sourceId;
                // The real vanilla operator store, used by /op and /deop (not a fake grant).
                boolean nativeOp;
                try{
                    server.getPlayerList().op(ordinary);
                    var entry=server.getPlayerList().getOps().get(ordinary);
                    nativeOp=entry!=null&&server.getProfilePermissions(ordinary)==entry.permissions()
                            &&entry.permissions()!=LevelBasedPermissionSet.ALL;
                }finally{server.getPlayerList().deop(ordinary);}
                boolean nativeDeop=server.getPlayerList().getOps().get(ordinary)==null
                        &&server.getProfilePermissions(ordinary)==LevelBasedPermissionSet.ALL;
                return new boolean[]{exact,noPromotion,refused,nativeOp,nativeDeop};
            }).get(5,TimeUnit.SECONDS);
            run.check("native-host-exact-profile-and-real-owner",facts[0],
                    "actual native player uses captured local HELLO identity and the original entity id");
            run.check("native-host-no-default-owner",facts[1],
                    "ordinary and mismatched UUID/name profiles do not receive sandbox-only owner privileges");
            run.check("native-host-wrong-wire-and-reentry-refused",facts[2],
                    "actual original source and local client-side wire cannot claim an already admitted host");
            run.check("native-host-vanilla-op-and-deop",facts[3]&&facts[4],
                    "actual local vanilla op store grants its native permission and removes it on deop");
        } catch(Exception failure){throw new IllegalStateException("Actual native host proof failed",failure);}
    }
}
