package io.github.kelemiao.oleland.kernel.execution;

/** No arbitrary console input. A step request pauses the world and advances the requested number of ticks. */
public record TickCommand(Kind kind, int value) {
    public enum Kind { PAUSE, RESUME, STEP, RATE }
    public static final TickCommand PAUSE = new TickCommand(Kind.PAUSE, 0);
    public static final TickCommand RESUME = new TickCommand(Kind.RESUME, 0);

    public TickCommand {
        boolean valid = switch (kind) {
            case PAUSE, RESUME -> value == 0;
            case STEP -> value == 1 || value == 10 || value == 100;
            case RATE -> value == 5 || value == 10 || value == 20;
        };
        if (!valid) throw new IllegalArgumentException(kind + " " + value);
    }

    public static TickCommand step(int ticks) { return new TickCommand(Kind.STEP, ticks); }
    public static TickCommand rate(int ticksPerSecond) { return new TickCommand(Kind.RATE, ticksPerSecond); }
}
