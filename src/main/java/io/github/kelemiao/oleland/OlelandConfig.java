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
 * <p>The file is written with its defaults when it is not there yet, so the one setting that is
 * off by default is easy to find and turn on without guessing its name.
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
    private static final String FILE_TEXT = """
            # Oleland settings.
            # The animation played when the sandbox takes over and when it gives the player back:
            # off, timestop (JOJO time stop) or gta (GrandTeleport-style camera flight). Off by default.
            animation=%s
            """;

    private static volatile Animation animation = Animation.OFF;

    private OlelandConfig() {
    }

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
    }

    /** Reads the settings file, writing the defaults first if it is missing. Call once at startup. */
    public static void load() {
        Path path = path();
        Animation found = Animation.OFF;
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
        } else {
            try {
                Path parent = path.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                Files.writeString(path, FILE_TEXT.formatted(Animation.OFF.id()), StandardCharsets.UTF_8);
            } catch (IOException failure) {
                OlelandClient.LOGGER.warn("Oleland: could not write its default settings file {}", path, failure);
            }
        }
        animation = found;
    }

    public static Animation animation() {
        return animation;
    }

    /** 切换动画并立刻写回配置文件。 */
    public static void setAnimation(Animation value) {
        animation = value;
        Path path = path();
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, FILE_TEXT.formatted(value.id()), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            OlelandClient.LOGGER.warn("Oleland: could not write its settings file {}", path, failure);
        }
    }
}
