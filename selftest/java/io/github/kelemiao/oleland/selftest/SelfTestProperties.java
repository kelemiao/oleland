package io.github.kelemiao.oleland.selftest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * What the launcher asked the harness to do, read from {@link SelfTest#PROPERTIES_FILE}.
 *
 * @param scenario     name of the scenario to run
 * @param host         address of the local test server
 * @param port         port of the local test server
 * @param resultFile   where the outcome ("PASS" or "FAIL" on the first line) is written
 * @param statusFile   where progress lines are appended while the scenario runs
 * @param ackFile      what the launcher writes when it is done with a step of the game; may be null
 * @param eventsFile   what the launcher did on the test server, one line per action; may be null
 * @param iterations   how often the "sandbox" scenario opens and closes the sandbox
 * @param stayTicks    how long the "smoke" scenario stays in the world
 * @param soakSeconds  how long the "soak" scenario stays in the sandbox
 * @param timeoutMillis absolute limit for the whole scenario
 */
record SelfTestProperties(
        String scenario,
        String host,
        int port,
        Path resultFile,
        Path statusFile,
        Path ackFile,
        Path eventsFile,
        int iterations,
        int stayTicks,
        int soakSeconds,
        long timeoutMillis) {

    static SelfTestProperties load(Path file) throws IOException {
        Map<String, String> values = new HashMap<>();
        for (String rawLine : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String line = rawLine.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int separator = line.indexOf('=');
            if (separator < 0) {
                throw new IllegalArgumentException("malformed line in " + file + ": " + line);
            }
            values.put(line.substring(0, separator).strip(), line.substring(separator + 1).strip());
        }

        Path resultFile = Path.of(required(values, "result", file));
        Path statusFile = values.containsKey("status")
                ? Path.of(values.get("status"))
                : Path.of(resultFile + ".status");
        Path ackFile = values.containsKey("ack") ? Path.of(values.get("ack")) : null;
        Path eventsFile = values.containsKey("events") ? Path.of(values.get("events")) : null;
        return new SelfTestProperties(
                required(values, "scenario", file),
                values.getOrDefault("host", "127.0.0.1"),
                Integer.parseInt(required(values, "port", file)),
                resultFile,
                statusFile,
                ackFile,
                eventsFile,
                Integer.parseInt(values.getOrDefault("iterations", "20")),
                Integer.parseInt(values.getOrDefault("stayTicks", "200")),
                Integer.parseInt(values.getOrDefault("soakSeconds", "600")),
                Long.parseLong(values.getOrDefault("timeoutSeconds", "420")) * 1000L);
    }

    private static String required(Map<String, String> values, String key, Path file) {
        String value = values.get(key);
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException("missing '" + key + "' in " + file);
        }
        return value;
    }
}
