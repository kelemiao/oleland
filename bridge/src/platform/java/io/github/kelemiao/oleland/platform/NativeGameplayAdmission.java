package io.github.kelemiao.oleland.platform;

import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.kernel.nativeplay.*;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.kyori.adventure.text.Component;

/** Exact reviewed Mojang-named Paper/Folia 1.21.11 adapter. Owner event only.
 * Uses the same native whitelist and readback as the Fabric executor, not whole player NBT. */
public final class NativeGameplayAdmission implements NativePlayerAdmission{
    private final PlatformGameplay source;
    private final AtomicBoolean claimed=new AtomicBoolean();
    private volatile boolean selected;
    private volatile String reason="";
    private volatile PlatformGameplay.Receipt receipt=new PlatformGameplay.Receipt(PlatformBackpack.State.WAITING,"");
    public NativeGameplayAdmission(PlatformGameplay source,World world)throws IOException{
        this.source=source;
        var registries=((CraftWorld)world).getHandle().getServer().registryAccess();
        NativePlatformGameplay.verify(source,registries);
    }
    public String reason(){return reason;}
    public boolean allowed(UUID id){return source.profile().equals(id)&&!claimed.get()&&state()==PlatformBackpack.State.WAITING;}
    public void selected(UUID id,boolean fresh){if(allowed(id)&&fresh)selected=true;}
    public PlatformBackpack.State state(){return receipt.state();}
    @Override public PlatformGameplay.Receipt gameplayReceipt(){return receipt;}

    public void join(Player bukkit,Location landing,boolean owner){
        if(!owner){
            fail("wrong entity owner");
            bukkit.getScheduler().run(org.bukkit.plugin.java.JavaPlugin.getProvidingPlugin(getClass()),
                    task->bukkit.kick(Component.text("Native gameplay owner unavailable")),()->{});
            return;
        }
        if(!allowed(bukkit.getUniqueId())||!claimed.compareAndSet(false,true)){bukkit.kick(Component.text("No pending native gameplay handoff"));return;}
        if(!selected||landing==null||!landing.getWorld().equals(bukkit.getWorld())||bukkit.getLocation().distanceSquared(landing)>0.000001
                ||!bukkit.getItemOnCursor().getType().isAir()){
            fail("fresh player or safe landing mismatch");bukkit.kick(Component.text("Native gameplay handoff refused"));return;
        }
        var player=((CraftPlayer)bukkit).getHandle();
        NativePlayerData.Decoded before=null;int originalHeld=player.getInventory().getSelectedSlot();
        boolean mutated=false;
        try{
            var expected=NativePlatformGameplay.verify(source,player.registryAccess());
            before=NativePlayerData.decode(NativePlayerData.bytes(NativePlayerData.captureTag(player)),player.registryAccess());
            if(!before.inventory().isEmpty()||!before.state().enderItems().isEmpty()||!before.state().effects().isEmpty()
                    ||player.getInventory().getContainerSize()!=43)
                throw new IOException("Nonempty native player or incompatible inventory layout");
            mutated=true;
            NativePlayerData.restore(player,expected);player.getInventory().setSelectedSlot(source.held());
            // Capture once more on this actual owner, after selected slot has been applied.
            var observed=NativePlayerData.captureTag(player);
            int selectedSlot=player.getInventory().getSelectedSlot();
            String digest=NativePlatformGameplay.proof(player.getUUID(),selectedSlot,observed);
            if(!source.proof().equals(digest)||selectedSlot!=source.held())
                throw new IOException("Native typed gameplay proof or selected slot differs, held="+selectedSlot);
            if(!observed.equals(expected.canonical()))
                throw new IOException("Actual native player state differs");
            sync(player);
            receipt=new PlatformGameplay.Receipt(PlatformBackpack.State.VERIFIED,digest);
        }catch(Exception|LinkageError invalid){
            reason="native owner restore/readback: "+invalid.getClass().getSimpleName()+": "+invalid.getMessage();
            if(mutated&&before!=null)try{
                player.getInventory().clearContent();player.getEnderChestInventory().clearContent();player.removeAllEffects();
                NativePlayerData.restore(player,before);player.getInventory().setSelectedSlot(originalHeld);sync(player);
            }catch(Exception|LinkageError rollback){reason+="; rollback refused, disposable process must retire";}
            fail(reason);bukkit.kick(Component.text("Native gameplay handoff refused"));
        }
    }
    private static void sync(ServerPlayer player){
        NativePlayerData.synchronize(player);
        var metadata=player.getEntityData().getNonDefaultValues();
        if(metadata!=null)player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket(player.getId(),metadata));
        player.connection.send(new ClientboundSetHeldSlotPacket(player.getInventory().getSelectedSlot()));
        player.inventoryMenu.broadcastFullState();
    }
    private void fail(String why){reason=why;receipt=new PlatformGameplay.Receipt(PlatformBackpack.State.FAILED,"");}
}
