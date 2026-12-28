package io.github.kelemiao.oleland.platform;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.concurrent.atomic.AtomicInteger;

/** Only loaded in a purpose-built test installation. No fixture code ships in the production bridge. */
public final class PlatformFixturePlugin extends JavaPlugin implements Listener {
    private final AtomicInteger ready=new AtomicInteger();
    @Override public void onEnable() {
        if(System.getenv("OLELAND_PLATFORM_BRIDGE_V1")!=null)
            getServer().getPluginManager().registerEvents(this,this);
    }
    @EventHandler public void loaded(ServerLoadEvent event) {
        if(event.getType()!=ServerLoadEvent.LoadType.STARTUP) return;
        World world=getServer().getWorld("world");
        if(world==null || !"127.0.0.1".equals(getServer().getIp())) throw new IllegalStateException("Not a local fixture");
        seed(world,0,64,Material.REDSTONE_BLOCK);
        seed(world,64,0,Material.REDSTONE_LAMP);
    }
    private void seed(World world,int chunk,int other,Material block) {
        getServer().getRegionScheduler().execute(this,world,chunk,0,()->{
            if(!getServer().isOwnedByCurrentRegion(world,chunk,0))
                throw new IllegalStateException("Fixture not scheduled on its region");
            world.addPluginChunkTicket(chunk,0,this);
            world.getBlockAt(chunk*16+1,64,1).setType(block,false);
            getLogger().info("OLELAND PLATFORM FIXTURE point="+chunk+" ownsOther="
                    +getServer().isOwnedByCurrentRegion(world,other,0));
            if(ready.incrementAndGet()==2) getLogger().info("OLELAND PLATFORM FIXTURE ready");
        });
    }
}
