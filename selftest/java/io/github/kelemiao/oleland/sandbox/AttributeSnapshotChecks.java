package io.github.kelemiao.oleland.sandbox;

import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import java.util.Set;

/** On the actual Minecraft client; compares the attribute fast path against native copies. */
public final class AttributeSnapshotChecks {
    private static AttributeInstance attribute(double base) {
        var result = new AttributeInstance(Attributes.MOVEMENT_SPEED, ignored -> {});
        result.setBaseValue(base);
        return result;
    }

    private static void require(boolean ok, String label) {
        if (!ok) throw new AssertionError("native attribute snapshot: " + label);
    }

    private static void equal(AttributeInstance expected, AttributeInstance actual, String label) {
        require(expected.pack().equals(actual.pack()), label + " base/permanent");
        require(expected.getModifiers().equals(actual.getModifiers()), label + " complete modifiers");
        require(Double.doubleToLongBits(expected.getValue()) == Double.doubleToLongBits(actual.getValue()),
                label + " effective attribute");
    }

    public static String verify() {
        var original = attribute(0.4);
        var extra = new AttributeModifier(Identifier.parse("oleland:extra"),
                0.2, AttributeModifier.Operation.ADD_VALUE);
        var permanent = new AttributeModifier(Identifier.parse("oleland:permanent"),
                0.5, AttributeModifier.Operation.ADD_MULTIPLIED_BASE);
        var transientMod = new AttributeModifier(Identifier.parse("oleland:transient"),
                0.3, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        var oldEmpty = attribute(0);
        oldEmpty.replaceFrom(original);
        var empty = EntityMirrors.AttributeSnapshot.capture(original.pack(), original);
        require(empty.completeCopy() == null, "empty path selected");

        // The source continues changing: the capture must remain immutable.
        original.setBaseValue(0.7);
        original.addTransientModifier(extra);
        var plain = attribute(0.8);
        empty.restoreScreen(plain);
        equal(oldEmpty, plain, "empty to empty");
        var dirty = attribute(0.9);
        dirty.addPermanentModifier(permanent);
        dirty.addTransientModifier(extra);
        empty.restoreScreen(dirty);
        equal(oldEmpty, dirty, "empty restores over changed modifier state");
        var server = attribute(0.1);
        server.addTransientModifier(extra);
        empty.applyToServer(server);
        equal(oldEmpty, server, "empty server");

        original.removeModifiers();
        original.setBaseValue(0.4);
        original.addPermanentModifier(permanent);
        original.addTransientModifier(transientMod);
        var oldFull = attribute(0);
        oldFull.replaceFrom(original);
        var full = EntityMirrors.AttributeSnapshot.capture(original.pack(), original);
        require(full.completeCopy() != null, "full native copy selected");
        original.removeModifiers();
        original.setBaseValue(0.1);
        dirty.addTransientModifier(extra);
        full.restoreScreen(dirty);
        equal(oldFull, dirty, "full screen");
        require(dirty.getPermanentModifiers().equals(Set.of(permanent)), "permanent distinction");
        require(dirty.getModifiers().equals(Set.of(permanent, transientMod)), "transient distinction");
        var oldServer = attribute(0.1);
        oldServer.apply(oldFull.pack());
        server.addTransientModifier(extra);
        full.applyToServer(server);
        equal(oldServer, server, "server permanent-only parity");
        require(server.getModifiers().equals(Set.of(permanent)), "no synthetic transient server modifier");
        return "native empty and modified capture/restore, source changes, transient/permanent and effective value parity";
    }
}
