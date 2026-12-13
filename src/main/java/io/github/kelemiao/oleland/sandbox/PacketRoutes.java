package io.github.kelemiao.oleland.sandbox;

import net.minecraft.network.protocol.common.ClientboundClearDialogPacket;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ClientboundCustomReportDetailsPacket;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPopPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.common.ClientboundServerLinksPacket;
import net.minecraft.network.protocol.common.ClientboundShowDialogPacket;
import net.minecraft.network.protocol.common.ClientboundStoreCookiePacket;
import net.minecraft.network.protocol.common.ClientboundTransferPacket;
import net.minecraft.network.protocol.common.ClientboundUpdateTagsPacket;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundAnimatePacket;
import net.minecraft.network.protocol.game.ClientboundAwardStatsPacket;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundBossEventPacket;
import net.minecraft.network.protocol.game.ClientboundBundleDelimiterPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundChangeDifficultyPacket;
import net.minecraft.network.protocol.game.ClientboundChunkBatchFinishedPacket;
import net.minecraft.network.protocol.game.ClientboundChunkBatchStartPacket;
import net.minecraft.network.protocol.game.ClientboundChunksBiomesPacket;
import net.minecraft.network.protocol.game.ClientboundClearTitlesPacket;
import net.minecraft.network.protocol.game.ClientboundCommandSuggestionsPacket;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetDataPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundCooldownPacket;
import net.minecraft.network.protocol.game.ClientboundCustomChatCompletionsPacket;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundDebugBlockValuePacket;
import net.minecraft.network.protocol.game.ClientboundDebugChunkValuePacket;
import net.minecraft.network.protocol.game.ClientboundDebugEntityValuePacket;
import net.minecraft.network.protocol.game.ClientboundDebugEventPacket;
import net.minecraft.network.protocol.game.ClientboundDebugSamplePacket;
import net.minecraft.network.protocol.game.ClientboundDeleteChatPacket;
import net.minecraft.network.protocol.game.ClientboundDisguisedChatPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundGameTestHighlightPosPacket;
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundInitializeBorderPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacketData;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundMapItemDataPacket;
import net.minecraft.network.protocol.game.ClientboundMerchantOffersPacket;
import net.minecraft.network.protocol.game.ClientboundMountScreenOpenPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundMoveMinecartPacket;
import net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ClientboundOpenBookPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ClientboundOpenSignEditorPacket;
import net.minecraft.network.protocol.game.ClientboundPlaceGhostRecipePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerAbilitiesPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatEndPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatEnterPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatKillPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerLookAtPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerRotationPacket;
import net.minecraft.network.protocol.game.ClientboundProjectilePowerPacket;
import net.minecraft.network.protocol.game.ClientboundRecipeBookAddPacket;
import net.minecraft.network.protocol.game.ClientboundRecipeBookRemovePacket;
import net.minecraft.network.protocol.game.ClientboundRecipeBookSettingsPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveMobEffectPacket;
import net.minecraft.network.protocol.game.ClientboundResetScorePacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSelectAdvancementsTabPacket;
import net.minecraft.network.protocol.game.ClientboundServerDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetBorderCenterPacket;
import net.minecraft.network.protocol.game.ClientboundSetBorderLerpSizePacket;
import net.minecraft.network.protocol.game.ClientboundSetBorderSizePacket;
import net.minecraft.network.protocol.game.ClientboundSetBorderWarningDelayPacket;
import net.minecraft.network.protocol.game.ClientboundSetBorderWarningDistancePacket;
import net.minecraft.network.protocol.game.ClientboundSetCameraPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheCenterPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheRadiusPacket;
import net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket;
import net.minecraft.network.protocol.game.ClientboundSetDefaultSpawnPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSetDisplayObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityLinkPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundSetExperiencePacket;
import net.minecraft.network.protocol.game.ClientboundSetHealthPacket;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSetObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket;
import net.minecraft.network.protocol.game.ClientboundSetScorePacket;
import net.minecraft.network.protocol.game.ClientboundSetSimulationDistancePacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundStartConfigurationPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ClientboundTabListPacket;
import net.minecraft.network.protocol.game.ClientboundTagQueryPacket;
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.protocol.game.ClientboundTestInstanceBlockStatus;
import net.minecraft.network.protocol.game.ClientboundTickingStatePacket;
import net.minecraft.network.protocol.game.ClientboundTickingStepPacket;
import net.minecraft.network.protocol.game.ClientboundTrackedWaypointPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateAdvancementsPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateAttributesPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket;
import net.minecraft.network.protocol.Packet;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What becomes of each packet the sandbox's server sends: shown to the player, or left out because it
 * speaks of the sandbox's own session and not of the world on the screen. Every clientbound packet class
 * of the game is named here, and the self-test holds this table against the game's classes. Packets that
 * need more than a yes or no, such as game events or the first teleport, are dealt with before the table
 * is asked.
 *
 * <p>Left out is whatever would make the client act as if it had joined another server. Its world is the
 * real one and stays where it is, so the sandbox has nothing to say about the world border, the
 * scoreboard, the tab list, who is online, chunks as a whole, or registries and recipes. Of the time,
 * the weather and the difficulty it has everything to say once it is in charge, as any server has of
 * its client's: its world was made the screen's as it took the player in, see {@code SandboxSession}.
 */
public final class PacketRoutes {
    public enum Handling {
        APPLY,
        DROP,
    }

    /** Packets of the play protocol the player does not get to see. */
    private static final List<Class<?>> DROPPED_GAME = List.of(
            ClientboundCommandsPacket.class,
            ClientboundUpdateRecipesPacket.class,
            ClientboundPlayerInfoUpdatePacket.class,
            ClientboundPlayerInfoRemovePacket.class,
            ClientboundServerDataPacket.class,
            ClientboundSetDefaultSpawnPositionPacket.class,
            ClientboundSetChunkCacheCenterPacket.class,
            ClientboundSetChunkCacheRadiusPacket.class,
            ClientboundSetSimulationDistancePacket.class,
            ClientboundChunkBatchStartPacket.class,
            ClientboundLevelChunkWithLightPacket.class,
            ClientboundForgetLevelChunkPacket.class,
            ClientboundChunksBiomesPacket.class,
            ClientboundRecipeBookAddPacket.class,
            ClientboundRecipeBookRemovePacket.class,
            ClientboundRecipeBookSettingsPacket.class,
            ClientboundUpdateAdvancementsPacket.class,
            ClientboundAwardStatsPacket.class,
            ClientboundSelectAdvancementsTabPacket.class,
            ClientboundBossEventPacket.class,
            ClientboundCustomChatCompletionsPacket.class,
            ClientboundTrackedWaypointPacket.class,
            ClientboundTabListPacket.class,
            ClientboundInitializeBorderPacket.class,
            ClientboundSetBorderCenterPacket.class,
            ClientboundSetBorderLerpSizePacket.class,
            ClientboundSetBorderSizePacket.class,
            ClientboundSetBorderWarningDelayPacket.class,
            ClientboundSetBorderWarningDistancePacket.class,
            ClientboundSetPlayerTeamPacket.class,
            ClientboundSetDisplayObjectivePacket.class,
            ClientboundSetObjectivePacket.class,
            ClientboundSetScorePacket.class,
            ClientboundResetScorePacket.class,
            ClientboundDeleteChatPacket.class,
            ClientboundMapItemDataPacket.class,
            ClientboundRespawnPacket.class,
            ClientboundStartConfigurationPacket.class,
            ClientboundTickingStatePacket.class,
            ClientboundBundleDelimiterPacket.class);

    /** Packets of the common protocols the player does not get to see. */
    private static final List<Class<?>> DROPPED_COMMON = List.of(
            ClientboundUpdateTagsPacket.class,
            ClientboundStoreCookiePacket.class,
            ClientboundResourcePackPopPacket.class,
            ClientboundResourcePackPushPacket.class,
            ClientboundServerLinksPacket.class,
            ClientboundCustomReportDetailsPacket.class,
            ClientboundShowDialogPacket.class,
            ClientboundClearDialogPacket.class,
            ClientboundTransferPacket.class);

    /** The packets of the play and common protocols that are shown as they are. */
    private static final List<Class<?>> APPLIED = List.of(
            ClientboundCustomPayloadPacket.class,
            ClientboundDisconnectPacket.class,
            ClientboundKeepAlivePacket.class,
            ClientboundPingPacket.class,
            ClientboundAddEntityPacket.class,
            ClientboundAnimatePacket.class,
            ClientboundBlockChangedAckPacket.class,
            ClientboundBlockDestructionPacket.class,
            ClientboundBlockEntityDataPacket.class,
            ClientboundBlockEventPacket.class,
            ClientboundBlockUpdatePacket.class,
            ClientboundBundlePacket.class,
            ClientboundChangeDifficultyPacket.class,
            ClientboundChunkBatchFinishedPacket.class,
            ClientboundClearTitlesPacket.class,
            ClientboundCommandSuggestionsPacket.class,
            ClientboundContainerClosePacket.class,
            ClientboundContainerSetContentPacket.class,
            ClientboundContainerSetDataPacket.class,
            ClientboundContainerSetSlotPacket.class,
            ClientboundCooldownPacket.class,
            ClientboundDamageEventPacket.class,
            ClientboundDebugBlockValuePacket.class,
            ClientboundDebugChunkValuePacket.class,
            ClientboundDebugEntityValuePacket.class,
            ClientboundDebugEventPacket.class,
            ClientboundDebugSamplePacket.class,
            ClientboundDisguisedChatPacket.class,
            ClientboundEntityEventPacket.class,
            ClientboundEntityPositionSyncPacket.class,
            ClientboundExplodePacket.class,
            ClientboundGameEventPacket.class,
            ClientboundGameTestHighlightPosPacket.class,
            ClientboundHurtAnimationPacket.class,
            ClientboundLevelChunkPacketData.class,
            ClientboundLevelEventPacket.class,
            ClientboundLevelParticlesPacket.class,
            ClientboundLightUpdatePacket.class,
            ClientboundLightUpdatePacketData.class,
            ClientboundLoginPacket.class,
            ClientboundMerchantOffersPacket.class,
            ClientboundMountScreenOpenPacket.class,
            ClientboundMoveEntityPacket.class,
            ClientboundMoveMinecartPacket.class,
            ClientboundMoveVehiclePacket.class,
            ClientboundOpenBookPacket.class,
            ClientboundOpenScreenPacket.class,
            ClientboundOpenSignEditorPacket.class,
            ClientboundPlaceGhostRecipePacket.class,
            ClientboundPlayerAbilitiesPacket.class,
            ClientboundPlayerChatPacket.class,
            ClientboundPlayerCombatEndPacket.class,
            ClientboundPlayerCombatEnterPacket.class,
            ClientboundPlayerCombatKillPacket.class,
            ClientboundPlayerLookAtPacket.class,
            ClientboundPlayerPositionPacket.class,
            ClientboundPlayerRotationPacket.class,
            ClientboundProjectilePowerPacket.class,
            ClientboundRemoveEntitiesPacket.class,
            ClientboundRemoveMobEffectPacket.class,
            ClientboundRotateHeadPacket.class,
            ClientboundSectionBlocksUpdatePacket.class,
            ClientboundSetActionBarTextPacket.class,
            ClientboundSetCameraPacket.class,
            ClientboundSetCursorItemPacket.class,
            ClientboundSetEntityDataPacket.class,
            ClientboundSetEntityLinkPacket.class,
            ClientboundSetEntityMotionPacket.class,
            ClientboundSetEquipmentPacket.class,
            ClientboundSetExperiencePacket.class,
            ClientboundSetHealthPacket.class,
            ClientboundSetHeldSlotPacket.class,
            ClientboundSetPassengersPacket.class,
            ClientboundSetTimePacket.class,
            ClientboundSetPlayerInventoryPacket.class,
            ClientboundSetSubtitleTextPacket.class,
            ClientboundSetTitleTextPacket.class,
            ClientboundSetTitlesAnimationPacket.class,
            ClientboundSoundEntityPacket.class,
            ClientboundSoundPacket.class,
            ClientboundStopSoundPacket.class,
            ClientboundSystemChatPacket.class,
            ClientboundTagQueryPacket.class,
            ClientboundTakeItemEntityPacket.class,
            ClientboundTeleportEntityPacket.class,
            ClientboundTestInstanceBlockStatus.class,
            ClientboundTickingStepPacket.class,
            ClientboundUpdateAttributesPacket.class,
            ClientboundUpdateMobEffectPacket.class);

    private static final Map<Class<?>, Handling> TABLE = new HashMap<>();

    static {
        for (Class<?> type : DROPPED_GAME) {
            TABLE.put(type, Handling.DROP);
        }
        for (Class<?> type : DROPPED_COMMON) {
            TABLE.put(type, Handling.DROP);
        }
        for (Class<?> type : APPLIED) {
            if (TABLE.put(type, Handling.APPLY) != null) {
                throw new IllegalStateException(type + " is in two groups of the routing table");
            }
        }
    }

    private PacketRoutes() {
    }

    /**
     * What becomes of packets of {@code type}. The three movements of an entity are of classes of their own
     * and unnamed ones inherit, so a class is looked up through its superclasses up to the nearest one named.
     *
     * @return {@code null} for a class the table does not name
     */
    public static Handling of(Class<?> type) {
        for (Class<?> c = type; c != null && Packet.class.isAssignableFrom(c); c = c.getSuperclass()) {
            Handling handling = TABLE.get(c);
            if (handling != null) {
                return handling;
            }
        }
        return null;
    }

    /** Every class the table names; for the self-test that holds it against the game's packets. */
    public static int namedClasses() {
        return TABLE.size();
    }
}
