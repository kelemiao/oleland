package io.github.kelemiao.oleland;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Settings read once at startup from {@code config/oleland.properties}.
 *
 * <p>The file is written with its defaults when it is not there yet, so the one setting that is
 * off by default is easy to find and turn on without guessing its name.
 */
public final class OlelandConfig {
    private static final String FILE_NAME = "oleland.properties";
    private static final String TIME_STOP_ANIMATION = "timestop-animation";
    private static final String DEFAULT_FILE = """
            # Oleland settings.
            # Play the JOJO-style time-stop animation (sound, desaturation, title and black bars)
            # when the sandbox takes over. Off by default.
            timestop-animation=false
            """;

    private static volatile boolean timeStopAnimation;

    private OlelandConfig() {
    }

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
    }

    /** Reads the settings file, writing the defaults first if it is missing. Call once at startup. */
    public static void load() {
        Path path = path();
        boolean animation = false;
        if (Files.isRegularFile(path)) {
            Properties properties = new Properties();
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                properties.load(reader);
            } catch (IOException | IllegalArgumentException failure) {
                properties.clear();
                OlelandClient.LOGGER.warn("Oleland: could not read {}; the time-stop animation stays off", path, failure);
            }
            animation = Boolean.parseBoolean(properties.getProperty(TIME_STOP_ANIMATION, "false").trim());
        } else {
            try {
                Path parent = path.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                Files.writeString(path, DEFAULT_FILE, StandardCharsets.UTF_8);
            } catch (IOException failure) {
                OlelandClient.LOGGER.warn("Oleland: could not write its default settings file {}", path, failure);
            }
        }
        timeStopAnimation = animation;
    }

    public static boolean timeStopAnimation() {
        return timeStopAnimation;
    }

    /** 切换时停动画开关并立刻写回配置文件。 */
    public static void setTimeStopAnimation(boolean enabled) {
        timeStopAnimation = enabled;
        Path path = path();
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, """
                    # Oleland settings.
                    # Play the JOJO-style time-stop animation (sound, desaturation, title and black bars)
                    # when the sandbox takes over. Off by default.
                    timestop-animation=%s
                    """.formatted(enabled), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            OlelandClient.LOGGER.warn("Oleland: could not write its settings file {}", path, failure);
        }
    }
}
