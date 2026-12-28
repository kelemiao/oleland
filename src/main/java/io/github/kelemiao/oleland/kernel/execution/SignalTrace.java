package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** Bounded, ordered, immutable readings from the simulation's own tick boundary.
 * A missing chunk differs from a loaded block with no known signal property.
 * No client objects, arbitrary commands or chunk-loading requests cross the bridge.
 */
public record SignalTrace(long generation, List<Point> points, List<Frame> frames) {
    public static final int CHANNELS = 4, LIMIT = 240;

    public record Point(int x, int y, int z) {
        public Point {
            if (x < -29999984 || x >= 29999984 || z < -29999984 || z >= 29999984 || y < -2048 || y >= 2048)
                throw new IllegalArgumentException("Probe outside world bounds");
        }
        void write(DataOutput out) throws IOException {
            out.writeInt(x); out.writeInt(y); out.writeInt(z);
        }
        static Point read(DataInput in) throws IOException {
            return new Point(in.readInt(), in.readInt(), in.readInt());
        }
    }

    public record Sample(String block, int power) {
        public static final Sample UNLOADED = new Sample("", -1);
        public Sample {
            if (block == null || block.length() > 128 || power < -1 || power > 15
                    || (block.isEmpty() ? power != -1 : !block.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")))
                throw new IllegalArgumentException("Invalid probe reading");
        }
        public boolean loaded() { return !block.isEmpty(); }
        public boolean known() { return power >= 0; }
        void write(DataOutput out) throws IOException { out.writeUTF(block); out.writeByte(power); }
        static Sample read(DataInput in) throws IOException {
            return new Sample(in.readUTF(), in.readByte());
        }
    }

    public record Frame(long gameTime, List<Sample> samples) {
        public Frame {
            samples = List.copyOf(samples);
            if (gameTime < 0 || samples.isEmpty() || samples.size() > CHANNELS)
                throw new IllegalArgumentException("Invalid game tick or sample count");
        }
    }

    public SignalTrace {
        points = validatePoints(points);
        frames = List.copyOf(frames);
        if (generation < 0 || frames.size() > LIMIT || (points.isEmpty() && !frames.isEmpty()))
            throw new IllegalArgumentException("Invalid trace size or generation");
        long previous = -1;
        for (var frame : frames) {
            if (frame.samples().size() != points.size() || frame.gameTime() <= previous)
                throw new IllegalArgumentException("Invalid trace ordering or channel count");
            previous = frame.gameTime();
        }
    }

    public static List<Point> validatePoints(List<Point> requested) {
        var copy = List.copyOf(requested);
        if (copy.size() > CHANNELS || new HashSet<>(copy).size() != copy.size())
            throw new IllegalArgumentException("Too many or duplicate probes");
        return copy;
    }

    void write(DataOutput out) throws IOException {
        out.writeLong(generation);
        out.writeByte(points.size());
        for (var point : points) point.write(out);
        out.writeShort(frames.size());
        for (var frame : frames) {
            out.writeLong(frame.gameTime());
            for (var sample : frame.samples()) sample.write(out);
        }
    }

    static SignalTrace read(DataInput in) throws IOException {
        try {
            long generation = in.readLong();
            int count = in.readUnsignedByte();
            if (count > CHANNELS) throw new IOException("Invalid probe count");
            var points = new ArrayList<Point>(count);
            for (int i=0; i<count; i++) points.add(Point.read(in));
            int size = in.readUnsignedShort();
            if (size > LIMIT || (count == 0 && size != 0)) throw new IOException("Invalid trace length");
            var frames = new ArrayList<Frame>(size);
            for (int i=0; i<size; i++) {
                long time = in.readLong();
                var samples = new ArrayList<Sample>(count);
                for (int j=0; j<count; j++) samples.add(Sample.read(in));
                frames.add(new Frame(time, samples));
            }
            return new SignalTrace(generation, points, frames);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid signal trace", invalid);
        }
    }
}
