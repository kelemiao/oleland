package io.github.kelemiao.oleland.platform;

import io.github.kelemiao.oleland.kernel.execution.*;
import java.util.List;
import org.bukkit.World;

/** Optional exact-reviewed native Paper adapter. The ordinary API-only platform
 * bridge has no capability if this separately compiled class is missing. */
public interface PaperActiveAccess {
    void restoreBeforeLoad(World world,int x,int z,WorldContext context)throws Exception;
    boolean ticking(World world,int x,int z)throws Exception;
    PaperActivePlan.Reading restoreEvents(World world,int x,int z,List<PaperActivePlan.Event> events)throws Exception;
    PaperActivePlan.Reading read(World world,int x,int z)throws Exception;
}