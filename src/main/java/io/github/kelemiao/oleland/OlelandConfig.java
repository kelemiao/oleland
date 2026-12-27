package io.github.kelemiao.oleland;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

/**
 * Settings read once at startup from {@code config/oleland.properties}.
 *
 * <p>The file is written with its defaults when it is not there yet, so the settings are easy to
 * find and turn on without guessing their names.
 */
public final class OlelandConfig {
    /** 进入沙盒与离开沙盒时播放的动画。 */
    public enum Animation {
        OFF,
        SURGE,
        TIMESTOP,
        GTA,
        HEAVEN;

        static Animation parse(String text) {
            String value = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
            for (Animation animation : values()) {
                if (animation.id().equals(value)) {
                    return animation;
                }
            }
            return OFF;
        }

        String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        /** 是否用 GTA 风格的飞行镜头：只有 GTA 动画。天堂制造与它无关，是天空的时间加速。 */
        public boolean cameraFlight() {
            return this == GTA;
        }
    }

    /** 沙盒的内容从哪里来：真实世界此刻的快照，还是 Litematica 的投影。 */
    public enum ContentSource {
        WORLD,
        LITEMATICA;

        static ContentSource parse(String text) {
            String value = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
            for (ContentSource source : values()) {
                if (source.id().equals(value)) {
                    return source;
                }
            }
            return WORLD;
        }

        String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private static final String FILE_NAME = "oleland.properties";
    private static final String ANIMATION = "animation";
    private static final String CONTENT_SOURCE = "content-source";
    private static final String CHAT_SYNC = "chat-sync";
    private static final String SANDBOX_HUD = "sandbox-hud";
    /** 0.2.12 及以前的键：只有开 / 关，读到 true 即当作时停动画。 */
    private static final String OLD_TIME_STOP_ANIMATION = "timestop-animation";
    /** 本轮 WIP 曾用过的聊天同步键，仅在 chat-sync 缺失时兼容读取。 */
    private static final String OLD_CHAT_SYNC = "sync-server-chat";
    private static final String SYNC_OTHER_PLAYERS = "sync-other-players";
    private static final String SYNC_REAL_WORLD_CHANGES = "sync-real-world-changes";
    private static final String FORCE_LOAD_SANDBOX = "force-load-sandbox";
    private static final String SYNC_SERVER_COMMANDS = "sync-server-commands";
    private static final String ATTACK_PLAYERS = "attack-players";
    private static final String LEAVE_WHEN_HURT = "leave-when-hurt";

    private static final String FILE_TEXT = """
            # Oleland settings.
            # The animation played when the sandbox takes over and when it gives the player back:
            # off, surge (depth wave), timestop (JOJO time stop), gta (GrandTeleport-style camera flight) or
            # heaven (Made in Heaven: the sky's time spins fast, days and nights going by). Surge by default.
            animation=%s
            # Whether the real server's chat still comes to the screen in the sandbox and what is
            # typed goes to the real server; commands still run in the sandbox. On by default.
            chat-sync=%s
            # Show the real server's other players, their movement and their actions in the sandbox.
            # They are seen only; their operations do not change anything in the sandbox.
            sync-other-players=%s
            # Apply the real server's world changes (including other players' changes and commands
            # sent by the real server) to the sandbox's blocks.
            sync-real-world-changes=%s
            # Send commands typed in the sandbox to the real server as the real player, show the real
            # server's command feedback in the sandbox and apply their effects to the sandbox. Commands
            # the real player may not use (administrator commands) are filtered out and stay local.
            sync-server-commands=%s
            # Keep every captured sandbox chunk loaded and ticking, including teleport destinations.
            force-load-sandbox=%s
            # Whether hitting another player in the sandbox answers there. Other players have no body of
            # their own in the sandbox's server, so the hit is shown on their picture on the screen.
            attack-players=%s
            # Show the "in sandbox" badge and the mod version at the top of the screen.
            sandbox-hud=%s
            # Where the sandbox's content comes from: world (the real world around you, frozen when
            # you enter) or litematica (the Litematica schematic placement selected in the game).
            content-source=%s
            # Leave the sandbox at once when the real server says your body is hurt, knocked back or
            # killed. Off by default: a noticeable warning is shown instead, with a way to leave and
            # a button to turn this on.
            leave-when-hurt=%s
            # Visual preferences. Positions are top left/centre/right, then bottom left/centre/right.
            hud-style=classic
            hud-position=%d
            hud-size=%d
            ui-scale=%d
            ui-matrix=%s
            ui-directions=%s
            ui-reduce-motion=%s
            """;

    private static final Animation DEFAULT_ANIMATION = Animation.SURGE;
    private static volatile Animation animation = DEFAULT_ANIMATION;
    private static volatile ContentSource contentSource = ContentSource.WORLD;
    private static volatile boolean chatSync = true;
    private static volatile boolean syncOtherPlayers;
    private static volatile boolean syncRealWorldChanges;
    private static volatile boolean syncServerCommands;
    private static volatile boolean forceLoadSandbox;
    private static volatile boolean sandboxHud = true;
    private static volatile boolean attackPlayers = true;
    private static volatile boolean leaveWhenHurt;
    private static int hudPosition = 0, hudSize = 1, uiScale = 100;
    private static boolean matrix, directions, reduceMotion;

    private OlelandConfig() {
    }

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
    }

    /** Reads the settings file, writing the defaults first if it is missing. Call once at startup. */
    public static void load() {
        Path path = path();
        Animation found = DEFAULT_ANIMATION;
        boolean chat = true;
        boolean otherPlayers = false;
        boolean realWorldChanges = false;
        boolean serverCommands = false;
        boolean forceLoad = false;
        boolean hud = true;
        boolean attack = true;
        boolean leaveHurt = false;
        ContentSource content = ContentSource.WORLD;
        if (Files.isRegularFile(path)) {
            Properties properties = new Properties();
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                properties.load(reader);
            } catch (IOException | IllegalArgumentException failure) {
                properties.clear();
                OlelandClient.LOGGER.warn("Oleland: could not read {}; the default settings are used", path, failure);
            }
            String value = properties.getProperty(ANIMATION);
            if (value != null) {
                found = Animation.parse(value);
            } else if (properties.containsKey(OLD_TIME_STOP_ANIMATION)) {
                found = readBoolean(properties, OLD_TIME_STOP_ANIMATION) ? Animation.TIMESTOP : Animation.OFF;
            }
            String chatValue = properties.getProperty(CHAT_SYNC);
            if (chatValue == null) {
                chatValue = properties.getProperty(OLD_CHAT_SYNC);
            }
            if (chatValue != null) {
                chat = !"false".equalsIgnoreCase(chatValue.trim());
            }
            otherPlayers = readBoolean(properties, SYNC_OTHER_PLAYERS);
            realWorldChanges = readBoolean(properties, SYNC_REAL_WORLD_CHANGES);
            serverCommands = readBoolean(properties, SYNC_SERVER_COMMANDS);
            forceLoad = readBoolean(properties, FORCE_LOAD_SANDBOX);
            String hudValue = properties.getProperty(SANDBOX_HUD);
            if (hudValue != null) {
                hud = !"false".equalsIgnoreCase(hudValue.trim());
            }
            String attackValue = properties.getProperty(ATTACK_PLAYERS);
            if (attackValue != null) {
                attack = !"false".equalsIgnoreCase(attackValue.trim());
            }
            String contentValue = properties.getProperty(CONTENT_SOURCE);
            if (contentValue != null) {
                content = ContentSource.parse(contentValue);
            }
            leaveHurt = readBoolean(properties, LEAVE_WHEN_HURT);
            hudPosition = number(properties, "hud-position", 0, 0, 5);
            // 0.3.67/68 wrote the top-centre default even if the user never opened HUD fitting.
            if (!properties.containsKey("hud-style") && hudPosition == 1) hudPosition = 0;
            hudSize = number(properties, "hud-size", 1, 0, 2);
            uiScale = number(properties, "ui-scale", 100, 80, 150);
            matrix = readBoolean(properties, "ui-matrix");
            directions = readBoolean(properties, "ui-directions");
            reduceMotion = readBoolean(properties, "ui-reduce-motion");
        } else {
            write(found, true, false, false, false, false, true, true, ContentSource.WORLD, false);
        }
        contentSource = content;
        animation = found;
        chatSync = chat;
        syncOtherPlayers = otherPlayers;
        syncRealWorldChanges = realWorldChanges;
        syncServerCommands = serverCommands;
        forceLoadSandbox = forceLoad;
        sandboxHud = hud;
        attackPlayers = attack;
        leaveWhenHurt = leaveHurt;
    }

    private static int number(Properties settings, String key, int fallback, int min, int max) {
        try {
            return Math.clamp(Integer.parseInt(settings.getProperty(key, "").trim()), min, max);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    public static int hudPosition() { return hudPosition; }
    public static int hudSize() { return hudSize; }
    public static int uiScale() { return uiScale; }
    public static boolean matrix() { return matrix; }
    public static boolean directions() { return directions; }
    public static boolean reduceMotion() { return reduceMotion; }
    public static void setScale(int value) { uiScale = Math.clamp(value, 80, 150); save(); }
    public static void setMatrix(boolean value) { matrix = value; save(); }
    public static void setDirections(boolean value) { directions = value; save(); }
    public static void setReduceMotion(boolean value) { reduceMotion = value; save(); }
    public static void setBadge(int position, int size) {
        hudPosition = Math.clamp(position, 0, 5);
        hudSize = Math.clamp(size, 0, 2);
        save();
    }

    private static boolean readBoolean(Properties properties, String key) {
        return Boolean.parseBoolean(properties.getProperty(key, "false").trim());
    }

    /** 沙盒的内容来源：真实世界的快照（默认）或 Litematica 投影。 */
    public static ContentSource contentSource() {
        return contentSource;
    }

    /** 切换沙盒的内容来源并立刻写回配置文件。 */
    public static void setContentSource(ContentSource value) {
        contentSource = value;
        save();
    }

    public static Animation animation() {
        return animation;
    }

    /** 切换动画并立刻写回配置文件。 */
    public static void setAnimation(Animation value) {
        animation = value;
        save();
    }

    /** 沙盒里是否仍收真实服务器的聊天、自己说的话也发给真实服务器（指令仍留在沙盒里执行）。 */
    public static boolean chatSync() {
        return chatSync;
    }

    /** 切换沙盒聊天同步并立刻写回配置文件。 */
    public static void setChatSync(boolean value) {
        chatSync = value;
        save();
    }

    /** Whether the real server's other players are shown moving and acting in the sandbox. */
    public static boolean syncOtherPlayers() {
        return syncOtherPlayers;
    }

    /** Turns showing the real server's other players in the sandbox on or off. */
    public static void setSyncOtherPlayers(boolean enabled) {
        syncOtherPlayers = enabled;
        save();
    }

    /** Whether the real server's world changes are applied to the sandbox's blocks. */
    public static boolean syncRealWorldChanges() {
        return syncRealWorldChanges;
    }

    /** Turns applying the real server's world changes to the sandbox's blocks on or off. */
    public static void setSyncRealWorldChanges(boolean enabled) {
        syncRealWorldChanges = enabled;
        save();
    }

    /** Whether commands typed in the sandbox are mapped to the real server and its feedback is shown. */
    public static boolean syncServerCommands() {
        return syncServerCommands;
    }

    /** Turns mapping commands typed in the sandbox to the real server on or off. */
    public static void setSyncServerCommands(boolean enabled) {
        syncServerCommands = enabled;
        save();
    }

    public static boolean forceLoadSandbox() {
        return forceLoadSandbox;
    }

    public static void setForceLoadSandbox(boolean enabled) {
        forceLoadSandbox = enabled;
        save();
    }

    /** Whether the sandbox badge and version are drawn at the top of the screen. */
    public static boolean sandboxHud() {
        return sandboxHud;
    }

    /** Turns the top-of-screen sandbox marker on or off. */
    public static void setSandboxHud(boolean enabled) {
        sandboxHud = enabled;
        save();
    }

    /**
     * 沙盒里打其他玩家时，是否在他们的影像上演出受击。他们在沙盒服务端里没有身体，
     * 打了本来什么都不会发生；开着就在屏幕上闪红、叫一声。
     */
    public static boolean attackPlayers() {
        return attackPlayers;
    }

    /** 切换「沙盒中可攻击其他玩家」并立刻写回配置文件。 */
    public static void setAttackPlayers(boolean enabled) {
        attackPlayers = enabled;
        save();
    }

    /** 沙盒期间真实世界的本体挨打、被击退或被打死时，是否直接离开沙盒（开着）还是只弹出警告（关着，默认）。 */
    public static boolean leaveWhenHurt() {
        return leaveWhenHurt;
    }

    /** 切换「本体受伤时自动离开沙盒」并立刻写回配置文件。 */
    public static void setLeaveWhenHurt(boolean enabled) {
        leaveWhenHurt = enabled;
        save();
    }

    /** Writes every current setting back to the settings file. */
    private static void save() {
        write(animation, chatSync, syncOtherPlayers, syncRealWorldChanges, syncServerCommands, forceLoadSandbox, attackPlayers, sandboxHud, contentSource, leaveWhenHurt);
    }

    private static void write(Animation animation, boolean chat, boolean otherPlayers,
                              boolean realWorldChanges, boolean serverCommands, boolean forceLoad, boolean attack, boolean hud,
                              ContentSource contentSource, boolean leaveHurt) {
        Path path = path();
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, FILE_TEXT.formatted(animation.id(), chat, otherPlayers,
                    realWorldChanges, serverCommands, forceLoad, attack, hud, contentSource.id(), leaveHurt,
                    hudPosition, hudSize, uiScale, matrix, directions, reduceMotion), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            OlelandClient.LOGGER.warn("Oleland: could not write its settings file {}", path, failure);
        }
    }
}
