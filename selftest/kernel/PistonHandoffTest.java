import io.github.kelemiao.oleland.kernel.PistonHandoff;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.PistonType;
import net.minecraft.world.level.material.FluidState;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class PistonHandoffTest implements BlockGetter {
    private final Map<BlockPos, BlockState> blocks = new HashMap<>();
    private final Map<BlockPos, BlockEntity> entities = new HashMap<>();

    public BlockEntity getBlockEntity(BlockPos pos) { return entities.get(pos); }
    public BlockState getBlockState(BlockPos pos) { return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState()); }
    public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
    public int getHeight() { return 384; }
    public int getMinY() { return -64; }

    static void run() throws Exception {
        for (Direction facing : Direction.values()) {
            new PistonHandoffTest().stroke(facing, true);
            new PistonHandoffTest().stroke(facing, false);
        }
        System.out.println("PASS piston handoff: 6 directions, both strokes, paired motion, landing, incomplete and conflicting frames");
    }

    void stroke(Direction facing, boolean push) throws Exception {
        BlockPos base = new BlockPos(-17, 48, -1);
        BlockPos head = base.relative(facing), far = head.relative(facing);
        BlockPos source = push ? head : base, load = push ? far : head;
        BlockState out = Blocks.STICKY_PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, facing)
                .setValue(PistonBaseBlock.EXTENDED, true);
        BlockState in = out.setValue(PistonBaseBlock.EXTENDED, false);
        BlockState cap = Blocks.PISTON_HEAD.defaultBlockState().setValue(PistonHeadBlock.FACING, facing)
                .setValue(PistonHeadBlock.TYPE, PistonType.STICKY);
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState moving = Blocks.MOVING_PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, facing);
        BlockState air = Blocks.AIR.defaultBlockState();
        var wire = new HashMap<>(Map.of(base, out, head, push ? stone : cap, far, air));
        var move = Map.entry(push ? head : far, stone);
        var moves = List.of(move);
        java.util.function.BooleanSupplier ready = () ->
                PistonHandoff.complete(base, facing, push, moves, wire::get, this);
        blocks.put(base, out);
        blocks.put(source, moving);
        blocks.put(load, moving);
        entities.put(source, new PistonMovingBlockEntity(source, moving, push ? cap : in, facing, push, true));
        check(!ready.getAsBoolean(), "missing payload");
        entities.put(load, new PistonMovingBlockEntity(load, moving, stone, facing, push, false));
        check(ready.getAsBoolean(), "paired");
        check(!PistonHandoff.complete(base, facing, push, List.of(), wire::get, this), "unknown");
        check(!PistonHandoff.complete(base, facing, push, List.of(move, move), wire::get, this), "multiple");
        wire.put(far, stone);
        check(!ready.getAsBoolean(), "conflicting destination");
        wire.put(far, air);
        var progress = PistonMovingBlockEntity.class.getDeclaredField("progress");
        progress.setAccessible(true);
        progress.setFloat(entities.get(load), 0.5f);
        check(!ready.getAsBoolean(), "different progresses");
        progress.setFloat(entities.get(source), 0.5f);
        check(ready.getAsBoolean(), "halfway");
        for (BlockState special : List.of(Blocks.SLIME_BLOCK.defaultBlockState(), Blocks.HONEY_BLOCK.defaultBlockState(),
                Blocks.TNT.defaultBlockState(), Blocks.PISTON.defaultBlockState(), Blocks.CHEST.defaultBlockState())) {
            if (push) wire.put(head, special);
            entities.put(load, new PistonMovingBlockEntity(load, moving, special, facing, push, false));
            progress.setFloat(entities.get(load), 0.5f);
            check(!PistonHandoff.complete(base, facing, push, List.of(Map.entry(move.getKey(), special)),
                    wire::get, this), "compound or special");
        }
        if (push) wire.put(head, stone);
        entities.put(load, new PistonMovingBlockEntity(load, moving, stone, facing, !push, false));
        progress.setFloat(entities.get(load), 0.5f);
        check(!ready.getAsBoolean(), "opposite stroke");
        entities.clear();
        wire.put(base, push ? out : in);
        wire.put(head, push ? cap : stone);
        wire.put(far, push ? stone : air);
        check(!ready.getAsBoolean(), "client still moving");
        blocks.putAll(wire);
        check(ready.getAsBoolean(), "landed");
        blocks.remove(push ? far : head);
        check(!ready.getAsBoolean(), "landed only on wire");
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
