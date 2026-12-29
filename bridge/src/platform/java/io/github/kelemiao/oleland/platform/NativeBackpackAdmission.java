package io.github.kelemiao.oleland.platform;

import io.github.kelemiao.oleland.kernel.execution.PlatformBackpack;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.Material;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import net.kyori.adventure.text.Component;

/** One profile, one fresh login, one attempt on the real player entity owner. */
final class NativeBackpackAdmission implements NativePlayerAdmission {
    final UUID id;
    private final int held;
    private final ItemStack[] expected=new ItemStack[PlatformBackpack.SIZE];
    private final AtomicBoolean claimed=new AtomicBoolean();
    private volatile boolean spawnSelected;
    private volatile String reason="";
    public String reason(){return reason;}
    private volatile PlatformBackpack.State state=PlatformBackpack.State.WAITING;

    NativeBackpackAdmission(PlatformBackpack bag)throws IOException{
        id=bag.profile();held=bag.held();
        for(var slot:bag.slots()){
            var material=Material.matchMaterial(slot.item());
            if(material==null||!material.isItem()||!material.getKey().toString().equals(slot.item()))
                throw new IOException("Native target material does not match");
            var stack=new ItemStack(material,slot.amount());
            if(stack.getAmount()!=slot.amount()||stack.getMaxStackSize()<slot.amount())throw new IOException("Invalid target stack count");
            if(slot.label()!=null){
                var text=Component.text(slot.label());var meta=stack.getItemMeta();meta.customName(text);
                if(!stack.setItemMeta(meta)||!text.equals(stack.getItemMeta().customName()))throw new IOException("Lossy target label");
            }
            expected[slot.index()]=stack;
        }
    }
    public boolean allowed(UUID profile){return id.equals(profile)&&!claimed.get()&&state==PlatformBackpack.State.WAITING;}
    public void selected(UUID profile,boolean fresh){if(allowed(profile)&&fresh)spawnSelected=true;}
    public PlatformBackpack.State state(){return state;}
    public void join(Player player,Location landing,boolean owner){
        // A rejoin or an unrelated identity can never obtain supplies or overwrite the receipt.
        if(!allowed(player.getUniqueId())||!claimed.compareAndSet(false,true)){
            player.kick(Component.text("This transfer is not available for this login"));return;
        }
        if(!owner){
            state=PlatformBackpack.State.FAILED;reason="not on player entity owner";
            player.getScheduler().run(org.bukkit.plugin.java.JavaPlugin.getProvidingPlugin(getClass()),task->player.kick(Component.text("Wrong admission owner")),()->{});
            return;
        }
        if(!spawnSelected||landing==null||!landing.getWorld().equals(player.getWorld())
                ||player.getLocation().distanceSquared(landing)>0.000001){
            reason="wrong fresh spawn or landing";reject(player);return;
        }
        var inventory=player.getInventory();var before=inventory.getContents();int previous=inventory.getHeldItemSlot();
        if(before.length!=43||Arrays.stream(before).anyMatch(i->i!=null&&!i.getType().isAir())
                ||!player.getItemOnCursor().getType().isAir()){
            reason="nonempty initial inventory, cursor or different slot layout ("+before.length+")";reject(player);return;
        }
        // All validation and conversion precedes any write. If the actual storage
        // disagrees, undo all slots and refuse the disposable player.
        try{
            // 1.21.11 Bukkit exposes 43 slots. Body/saddle (41/42) are not portable
            // player backpack slots: never write these and require both to stay empty.
            for(int i=0;i<expected.length;i++)if(expected[i]!=null)inventory.setItem(i,expected[i].clone());
            inventory.setHeldItemSlot(held);
            var after=inventory.getContents();
            boolean exact=after.length==before.length;
            for(int i=0;exact&&i<after.length;i++){
                var want=i<expected.length?expected[i]:null;var actual=after[i];
                exact=want==null?(actual==null||actual.getType().isAir()):want.equals(actual);
            }
            if(!exact||inventory.getHeldItemSlot()!=held)
                throw new IllegalStateException("Native owner inventory did not round-trip");
            player.updateInventory();
            state=PlatformBackpack.State.VERIFIED;
        }catch(RuntimeException failed){
            reason="native inventory write/readback mismatch";
            try{for(int i=0;i<expected.length;i++)if(expected[i]!=null)inventory.setItem(i,before[i]);inventory.setHeldItemSlot(previous);player.updateInventory();}
            finally{reject(player);}
        }
    }
    private void reject(Player player){state=PlatformBackpack.State.FAILED;player.kick(Component.text("Native inventory transfer refused"));}
}
