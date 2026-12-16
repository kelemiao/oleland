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

        /** 是否用 GTA 风格的飞行镜头：GTA 动画本身，以及借它镜头的「天堂制造」。 */
        public boolean cameraFlight() {
            return this == GTA || this == HEAVEN;
        }
    }

    private static final String FILE_NAME = "oleland.properties";
    private static final String ANIMATION = "animation";
    private static final String CHAT_SYNC = "chat-sync";
    /** 0.2.12 及以前的键：只有开 / 关，读到 true 即当作时停动画。 */
    private static final String OLD_TIME_STOP_ANIMATION = "timestop-animation";
    private static final String FILE_TEXT = """
            # Oleland settings.
            # The animation played when the sandbox takes over and when it gives the player back:
            # off, timestop (JOJO time stop), gta (GrandTeleport-style camera flight) or
            # heaven (Made in Heaven: the same flight while the sky's time spins). Off by default.
            animation=%s
            # Whether the real server's chat still comes to the screen in the sandbox and what is
            # typed goes to the real server; commands still run in the sandbox.
            chat-sync=%s
            """;

    private static volatile Animation animation = Animation.OFF;
    private static volatile boolean chatSync = true;

    private OlelandConfig() {
    }

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
    }

    /** Reads the settings file, writing the defaults first if it is missing. Call once at startup. */
    public static void load() {
        Path path = path();
        Animation found = Animation.OFF;
        boolean sync = true;
        if (Files.isRegularFile(path)) {
            Properties properties = new Properties();
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                properties.load(reader);
            } catch (IOException | IllegalArgumentException failure) {
                properties.clear();
                OlelandClient.LOGGER.warn("Oleland: could not read {}; no animation is played", path, failure);
            }
            String value = properties.getProperty(ANIMATION);
            if (value != null) {
                found = Animation.parse(value);
            } else if (Boolean.parseBoolean(properties.getProperty(OLD_TIME_STOP_ANIMATION, "false").trim())) {
                found = Animation.TIMESTOP;
            }
            String syncValue = properties.getProperty(CHAT_SYNC);
            if (syncValue != null) {
                sync = !"false".equalsIgnoreCase(syncValue.trim());
            }
        } else {
            write(Animation.OFF, true);
        }
        animation = found;
        chatSync = sync;
    }

    public static Animation animation() {
        return animation;
    }

    /** 沙盒里是否仍收真实服务器的聊天、自己说的话也发给真实服务器（指令仍留在沙盒里执行）。 */
    public static boolean chatSync() {
        return chatSync;
    }

    /** 切换动画并立刻写回配置文件。 */
    public static void setAnimation(Animation value) {
        animation = value;
        write(value, chatSync);
    }

    /** 切换沙盒聊天同步并立刻写回配置文件。 */
    public static void setChatSync(boolean value) {
        chatSync = value;
        write(animation, value);
    }

    private static void write(Animation animation, boolean sync) {
        Path path = path();
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, FILE_TEXT.formatted(animation.id(), Boolean.toString(sync)), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            OlelandClient.LOGGER.warn("Oleland: could not write its settings file {}", path, failure);
        }
    }
}
