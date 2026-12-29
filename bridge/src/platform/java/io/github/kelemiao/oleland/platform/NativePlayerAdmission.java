package io.github.kelemiao.oleland.platform;

import io.github.kelemiao.oleland.kernel.execution.*;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import java.util.UUID;

/** Common gate, no dependency on server internals. */
interface NativePlayerAdmission {
    boolean allowed(UUID profile);
    void selected(UUID profile,boolean fresh);
    PlatformBackpack.State state();
    String reason();
    void join(Player player,Location landing,boolean owner);
    default PlatformGameplay.Receipt gameplayReceipt(){return new PlatformGameplay.Receipt(PlatformBackpack.State.FAILED,"");}
}
