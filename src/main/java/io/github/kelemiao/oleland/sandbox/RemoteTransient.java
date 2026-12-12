package io.github.kelemiao.oleland.sandbox;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAnimatePacket;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.network.protocol.game.ClientboundClearTitlesPacket;
import net.minecraft.network.protocol.game.ClientboundCommandSuggestionsPacket;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundDebugBlockValuePacket;
import net.minecraft.network.protocol.game.ClientboundDebugChunkValuePacket;
import net.minecraft.network.protocol.game.ClientboundDebugEntityValuePacket;
import net.minecraft.network.protocol.game.ClientboundDebugEventPacket;
import net.minecraft.network.protocol.game.ClientboundDebugSamplePacket;
import net.minecraft.network.protocol.game.ClientboundDisguisedChatPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundGameTestHighlightPosPacket;
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundMerchantOffersPacket;
import net.minecraft.network.protocol.game.ClientboundMountScreenOpenPacket;
import net.minecraft.network.protocol.game.ClientboundPlaceGhostRecipePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatEndPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerLookAtPacket;
import net.minecraft.network.protocol.game.ClientboundProjectilePowerPacket;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket;
import net.minecraft.network.protocol.game.ClientboundTickingStepPacket;

import java.util.Set;

/**
 * What the real server sends that is over by the time the player is back: sounds, sparks, a step of
 * an animation, words. Showing it then would be noise from a moment that has passed. The state behind
 * it comes in the packets that are kept: where things are, what they hold, how they stand.
 *
 * <p>What someone said on the real server is left out too, as it was when the sandbox was another world:
 * the player was not there, and it reads like history.
 */
public final class RemoteTransient {
    private static final Set<Class<?>> TRANSIENT = Set.of(
            ClientboundSoundPacket.class,
            ClientboundSoundEntityPacket.class,
            ClientboundStopSoundPacket.class,
            ClientboundLevelEventPacket.class,
            ClientboundLevelParticlesPacket.class,
            ClientboundAnimatePacket.class,
            ClientboundEntityEventPacket.class,
            ClientboundBlockDestructionPacket.class,
            ClientboundHurtAnimationPacket.class,
            ClientboundDamageEventPacket.class,
            ClientboundTakeItemEntityPacket.class,
            ClientboundProjectilePowerPacket.class,
            ClientboundPlayerLookAtPacket.class,
            ClientboundMountScreenOpenPacket.class,
            ClientboundPlaceGhostRecipePacket.class,
            ClientboundSetEntityMotionPacket.class,
            ClientboundPlayerCombatEndPacket.class,
            ClientboundMerchantOffersPacket.class,
            ClientboundTickingStepPacket.class,
            ClientboundGameTestHighlightPosPacket.class,
            ClientboundDebugBlockValuePacket.class,
            ClientboundDebugChunkValuePacket.class,
            ClientboundDebugEntityValuePacket.class,
            ClientboundDebugEventPacket.class,
            ClientboundDebugSamplePacket.class,
            // Words and what was written over the screen.
            ClientboundPlayerChatPacket.class,
            ClientboundSystemChatPacket.class,
            ClientboundDisguisedChatPacket.class,
            ClientboundCommandSuggestionsPacket.class,
            ClientboundSetActionBarTextPacket.class,
            ClientboundSetTitleTextPacket.class,
            ClientboundSetSubtitleTextPacket.class,
            ClientboundSetTitlesAnimationPacket.class,
            ClientboundClearTitlesPacket.class);

    private RemoteTransient() {
    }

    /** Whether a packet of the real server is over by the time the player is back. */
    static boolean is(Packet<?> packet) {
        return TRANSIENT.contains(packet.getClass());
    }

    /** The same for a class; for the self-test. */
    public static boolean isType(Class<?> type) {
        return TRANSIENT.contains(type);
    }
}
