package io.github.kelemiao.oleland.kernel.execution;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.UUID;

/** Opt-in, single-profile overworld transfer. Payload can contain explicitly tagged gameplay state; no GameProfile properties, authority or login credentials. */
public record PlayerSnapshot(UUID id, long gameTime, double x, double y, double z,
                             float yaw, float pitch, int selected, byte[] inventory) {
    public static final int MAX_BYTES = 1024 * 1024;

    public PlayerSnapshot {
        if (id == null || gameTime < 0 || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || Math.abs(x) >= 30000000 || Math.abs(z) >= 30000000 || y < -64 || y >= 320
                || !Float.isFinite(yaw) || !Float.isFinite(pitch) || Math.abs(pitch) > 90
                || selected < 0 || selected > 8 || inventory == null || inventory.length < 1 || inventory.length > MAX_BYTES)
            throw new IllegalArgumentException("Invalid overworld player frame");
        inventory = inventory.clone();
    }

    @Override public byte[] inventory() { return inventory.clone(); }

    void write(DataOutput out) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
        out.writeLong(gameTime);
        out.writeDouble(x);
        out.writeDouble(y);
        out.writeDouble(z);
        out.writeFloat(yaw);
        out.writeFloat(pitch);
        out.writeByte(selected);
        out.writeInt(inventory.length);
        out.write(inventory);
    }

    static PlayerSnapshot read(DataInput in, UUID expected) throws IOException {
        var id = new UUID(in.readLong(), in.readLong());
        if (!id.equals(expected)) throw new IOException("Wrong player");
        long time = in.readLong();
        double x = in.readDouble(), y = in.readDouble(), z = in.readDouble();
        float yaw = in.readFloat(), pitch = in.readFloat();
        int selected = in.readUnsignedByte();
        int length = in.readInt();
        if (length < 1 || length > MAX_BYTES) throw new IOException("Invalid inventory length");
        var bytes = new byte[length];
        in.readFully(bytes);
        try {
            return new PlayerSnapshot(id, time, x, y, z, yaw, pitch, selected, bytes);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Malformed player frame", invalid);
        }
    }

    /** Binds a native owner's entire most recently observed frame to a one-shot
     * admission decision on the authenticated bridge. Not a player credential. */
    public byte[] receipt() {
        try {
            var bytes=new java.io.ByteArrayOutputStream();
            try(var out=new DataOutputStream(bytes)){write(out);}
            return java.security.MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray());
        }catch(IOException|java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }

    public enum Status {
        WAITING(0), SYNCING(1), UNAVAILABLE(2), CAPTURED(3), DEPARTED(4), REJECTED(5);
        private final int code;
        Status(int code) { this.code = code; }
    }

    public record Observation(Status status, PlayerSnapshot snapshot) {
        public Observation {
            if (status == null || (status == Status.CAPTURED) != (snapshot != null))
                throw new IllegalArgumentException("Inconsistent player observation");
        }

        void write(DataOutput out) throws IOException {
            out.writeByte(status.code);
            if (snapshot != null) snapshot.write(out);
        }

        static Observation read(DataInput in, UUID expected) throws IOException {
            int code = in.readUnsignedByte();
            for (var status : Status.values()) {
                if (code == status.code)
                    return new Observation(status, status == Status.CAPTURED ? PlayerSnapshot.read(in, expected) : null);
            }
            throw new IOException("Invalid player status");
        }
    }
}
