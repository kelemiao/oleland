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
 * <p>The file is written with its defaults when it is missing, so the settings are easy to
 * find and turn on without guessing their names.
 */
public final class OlelandConfig {
    /** 进入沙盒与离开沙盒时播放的动画。 */
    public enum Animation {
        OFF,
        TIMESTOP,
        GTA;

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
    }

    private static final String FILE_NAME = "oleland.properties";
    private static final String ANIMATION = "animation";
    /** 0.2.12 及以前的键：只有开 / 关，读到 true 即当作时停动画。 */
    private static final String OLD_TIME_STOP_ANIMATION = "timestop-animation";
    private static final String SYNC_OTHER_PLAYERS = "sync-other-players";
    private static final String SYNC_SERVER_CHAT = "sync-server-chat";
    private static final String SYNC_REAL_WORLD_CHANGES = "sync-real-world-changes";
    private static final String SYNC_SERVER_COMMANDS = "sync-server-commands";

    private static final String FILE_TEXT = """
            # Oleland settings.
            # The animation played when the sandbox takes over and when it gives the player back:
            # off, timestop (JOJO time stop) or gta (GrandTeleport-style camera flight). Off by default.
            animation=%s
            # Show the real server's other players, their movement and their actions in the sandbox.
            # They are seen only; their operations do not change anything in the sandbox.
            sync-other-players=%s
            # Show the real server's chat in the sandbox. What is said in the sandbox is sent to the
            # real server as the real player as well.
            sync-server-chat=%s
            # Apply the real server's world changes (including other players' changes and commands
            # sent by the real server) to the sandbox's blocks.
            sync-real-world-changes=%s
            # Send commands typed in the sandbox to the real server as the real player, show the real
            # server's command feedback in the sandbox and apply their effects to the sandbox. Commands
            # the real player may not use (administrator commands) are filtered out and stay local.
            sync-server-commands=%s
            """;

    private static volatile Animation animation = Animation.OFF;
    private static volatile boolean syncOtherPlayers;
    private static volatile boolean syncServerChat;
    private static volatile boolean syncRealWorldChanges;
    private static volatile boolean syncServerCommands;

    private OlelandConfig() {
    }

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
    }

    /** Reads the settings file, writing the defaults first if it is missing. Call once at startup. */
    public static void load() {
        Path path = path();
        Animation found = Animation.OFF;
        boolean otherPlayers = false;
        boolean serverChat = false;
        boolean realWorldChanges = false;
        boolean serverCommands = false;
        if (Files.isRegularFile(path)) {
            Properties properties = new Properties();
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                properties.load(reader);
            } catch (IOException | IllegalArgumentException failure) {
                properties.clear();
                OlelandClient.LOGGER.warn("Oleland: could not read {}; all optional features stay off", path, failure);
            }
            String value = properties.getProperty(ANIMATION);
            if (value != null) {
                found = Animation.parse(value);
            } else if (Boolean.parseBoolean(properties.getProperty(OLD_TIME_STOP_ANIMATION, "false").trim())) {
                found = Animation.TIMESTOP;
            }
            otherPlayers = readBoolean(properties, SYNC_OTHER_PLAYERS);
            serverChat = readBoolean(properties, SYNC_SERVER_CHAT);
            realWorldChanges = readBoolean(properties, SYNC_REAL_WORLD_CHANGES);
            serverCommands = readBoolean(properties, SYNC_SERVER_COMMANDS);
        } else {
            try {
                Path parent = path.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                Files.writeString(path, FILE_TEXT.formatted(Animation.OFF.id(), false, false, false, false),
                        StandardCharsets.UTF_8);
            } catch (IOException failure) {
                OlelandClient.LOGGER.warn("Oleland: could not write its default settings file {}", path, failure);
            }
        }
        animation = found;
        syncOtherPlayers = otherPlayers;
        syncServerChat = serverChat;
        syncRealWorldChanges = realWorldChanges;
        syncServerCommands = serverCommands;
    }

    private static boolean readBoolean(Properties properties, String key) {
        return Boolean.parseBoolean(properties.getProperty(key, "false").trim());
    }

    public static Animation animation() {
        return animation;
    }

    /** 切换动画并立刻写回配置文件。 */
    public static void setAnimation(Animation value) {
        animation = value;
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

    /** Whether real-server chat is shown in the sandbox and sandbox chat is sent to the real server. */
    public static boolean syncServerChat() {
        return syncServerChat;
    }

    /** Turns syncing chat with the real server on or off. */
    public static void setSyncServerChat(boolean enabled) {
        syncServerChat = enabled;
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

    /** Writes every current setting back to the settings file. */
    private static void save() {
        Path path = path();
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, FILE_TEXT.formatted(animation.id(), syncOtherPlayers, syncServerChat,
                    syncRealWorldChanges, syncServerCommands), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            OlelandClient.LOGGER.warn("Oleland: could not write its settings file {}", path, failure);
        }
    }
}
