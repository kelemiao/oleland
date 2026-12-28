package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.mixin.session.LevelAccessor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.level.storage.WorldData;

/**
 * The world as the real server had shown it when the sandbox was to take over, of what the sandbox's
 * server has to agree with the screen: the clock, the weather, the difficulty, the world border, and
 * whether the player may craft only what they know. Taken on the client's thread, see {@link #of};
 * read on the sandbox server's thread once its player is taken in, see {@link #applyTo}.
 *
 * <p>From taking over on, the screen is the sandbox's to say, as any server's is its client's: its
 * clock goes on from the real one's, and a {@code /time set}, a {@code /weather} or a
 * {@code /difficulty} in the sandbox shows. Taken again as the sandbox takes over, it is what the
 * screen is set back to on leaving, see {@link #restore}; what the real server said of the world since
 * comes with the packets it had kept.
 *
 * <p>Of the weather the client is told the rain and the thunder as they change, and that it rains
 * once the rain is up past a fifth ({@code Level.isRaining}). Which way they are going it is not
 * told, and that is what a world keeps: {@code Level.setRainLevel} sets what was and what is to the
 * same value on the client. So the session watches the screen's levels tick by tick to see which way
 * they moved, see {@code SandboxSession.watchTheWeather}. The weather of the sandbox's world does
 * not then change on its own: what comes to the screen from there is only what was asked for in the
 * sandbox.
 */
record WorldState(long gameTime, long dayTime, boolean dayTimeGoes,
                  float rain, boolean rainGoesUp, boolean raining, float thunder, boolean thunderGoesUp,
                  Difficulty difficulty, boolean difficultyLocked, Border border, boolean limitedCrafting) {

    /**
     * The world border as the client has it: where it is centred, how wide it is now, and what it does
     * to whoever crosses it.
     */
    record Border(double centerX, double centerZ, double size, double safeZone, double damagePerBlock,
                  int warningTime, int warningBlocks, int absoluteMaxSize) {

        static Border of(WorldBorder border) {
            return new Border(border.getCenterX(), border.getCenterZ(), border.getSize(), border.getSafeZone(),
                    border.getDamagePerBlock(), border.getWarningTime(), border.getWarningBlocks(), border.getAbsoluteMaxSize());
        }

        /**
         * As wide as it is on the screen now, and no wider or narrower on the way: the client's goes on
         * moving by itself, as it would without the sandbox. Said to whoever is in the dimension then,
         * which is nobody: the player is still where they waited, see {@code SandboxSession.takeThePlayerIn}.
         */
        void applyTo(WorldBorder border) {
            border.setCenter(centerX, centerZ);
            border.setSize(size);
            border.setSafeZone(safeZone);
            border.setDamagePerBlock(damagePerBlock);
            border.setWarningTime(warningTime);
            border.setWarningBlocks(warningBlocks);
            border.setAbsoluteMaxSize(absoluteMaxSize);
        }
    }

    /**
     * Takes the world as the screen shows it. Call on the client's thread.
     *
     * @param dayTimeGoes   whether the real server lets its day go on: it says so with every word of
     *                      the time, and the client goes by it too, see {@code SandboxSession.realDayTimeGoes}
     * @param rainGoesUp    whether the rain on the screen was going up or down when it last moved, see
     *                      {@code SandboxSession.watchTheWeather}
     * @param thunderGoesUp the same for the thunder
     */
    static WorldState of(ClientLevel level, LocalPlayer player, boolean dayTimeGoes, boolean rainGoesUp, boolean thunderGoesUp) {
        LevelAccessor levels = (LevelAccessor) level;
        return new WorldState(level.getGameTime(), level.getDayTime(), dayTimeGoes,
                levels.oleland$rainLevel(), rainGoesUp, level.getLevelData().isRaining(),
                levels.oleland$thunderLevel(), thunderGoesUp,
                level.getDifficulty(), level.getLevelData().isDifficultyLocked(), Border.of(level.getWorldBorder()),
                player.getDoLimitedCrafting());
    }

    /**
     * On the sandbox server's thread, before it says anything of the snapshot's dimension to its player:
     * its world is made the one the screen shows. Nothing is said of it to anyone.
     */
    void applyTo(MinecraftServer server, ServerLevel level) {
        ServerLevelData data = (ServerLevelData) level.getLevelData();
        data.setGameTime(gameTime);
        data.setDayTime(dayTime);
        GameRules rules = data.getGameRules();
        rules.set(GameRules.ADVANCE_TIME, dayTimeGoes, null);
        // The weather of the sandbox's world changes only when asked for in the sandbox.
        rules.set(GameRules.ADVANCE_WEATHER, false, null);
        rules.set(GameRules.LIMITED_CRAFTING, limitedCrafting, null);
        if (level.canHaveWeather()) {
            data.setRaining(rainGoesUp);
            data.setRainTime(0);
            data.setThunderTime(0);
            data.setClearWeatherTime(0);
            data.setThundering(thunderGoesUp);
            // Where the rain is on its way, so that it goes on from there as it did on the screen.
            level.setRainLevel(rain);
            level.setThunderLevel(thunder);
        }
        applyDifficultyTo(server);
        border.applyTo(level.getWorldBorder());
    }

    void applyDifficultyTo(MinecraftServer server) {
        WorldData world = server.getWorldData();
        world.setDifficulty(difficulty);
        world.setDifficultyLocked(difficultyLocked);
    }

    /**
     * On the client's thread, as the sandbox is left: the weather and the difficulty of the screen are
     * what they were when the sandbox took over. What the real server said of them since is handed over
     * after this, with the packets it had kept; so the screen is then as the real server knows it.
     */
    void restore(ClientLevel level) {
        level.getLevelData().setDifficulty(difficulty);
        level.getLevelData().setDifficultyLocked(difficultyLocked);
        if (level.canHaveWeather()) {
            level.getLevelData().setRaining(raining);
            level.setRainLevel(rain);
            level.setThunderLevel(thunder);
        }
    }
}
