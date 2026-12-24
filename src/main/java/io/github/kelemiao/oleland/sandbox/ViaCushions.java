package io.github.kelemiao.oleland.sandbox;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;

import java.util.List;

/** ViaBackwards 26.3 -> 26.2. The same item reaches us through a proxy or a client translator. */
public final class ViaCushions {
    private static final String ORIGINAL = "VB|Protocol26_3To26_2|id";

    public interface Seat {
        void oleland$setup(ItemStack item, BlockState carpet);
        ItemStack oleland$item();
    }

    public static DyeColor color(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return null;
        // ViaVersion's 26.3 registry has white through black at 1170..1185.
        int id = data.copyTag().getIntOr(ORIGINAL, -1);
        return id >= 1170 && id <= 1185 ? DyeColor.byId(id - 1170) : null;
    }

    public static BlockState carpet(DyeColor color) {
        return BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(color.getName() + "_carpet")).defaultBlockState();
    }

    // Via represents an entity with no associated item stack. Rebuild the 26.3 mapping for its drop.
    static void restore(FallingBlockEntity block, DyeColor color) {
        var state = carpet(color);
        var item = new ItemStack(state.getBlock());
        CompoundTag tag = new CompoundTag();
        tag.putInt(ORIGINAL, 1170 + color.getId());
        tag.putBoolean("VB|Protocol26_3To26_2|added_custom_model_data", true);
        tag.putBoolean("VB|Protocol26_3To26_2|added_custom_name", true);
        tag.putBoolean("VB|injected_cmd", true);
        tag.putBoolean("VV|custom_data", true);
        String name = color.getName() + "_cushion";
        item.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        item.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(List.of(921f + color.getId()),
                List.of(), List.of("minecraft:" + name), List.of()));
        StringBuilder title = new StringBuilder("26.3");
        for (String word : name.split("_")) title.append(' ').append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        item.set(DataComponents.CUSTOM_NAME, Component.translatableWithFallback("vb.item." + name, title.toString())
                .withStyle(Style.EMPTY.withColor(net.minecraft.ChatFormatting.WHITE).withItalic(false)));
        block.setNoGravity(true);
        block.dropItem = false;
        ((Seat) block).oleland$setup(item, state);
    }

    public static boolean seat(Entity entity) {
        return entity instanceof FallingBlockEntity block && block.isNoGravity()
                && block.getBlockState().is(BlockTags.WOOL_CARPETS)
                && block.level().getServer() instanceof SandboxServer
                && !((Seat) block).oleland$item().isEmpty();
    }

    private static double top(ServerLevel level, BlockPos pos) {
        var shape = level.getBlockState(pos).getCollisionShape(level, pos);
        if (shape.isEmpty()) return Double.NaN;
        double height = shape.max(Direction.Axis.Y);
        var surface = Shapes.box(.01, height - .001, .01, .99, height, .99);
        return Shapes.joinIsNotEmpty(surface, shape,
                BooleanOp.ONLY_FIRST) ? Double.NaN : pos.getY() + height;
    }

    public static void tick(FallingBlockEntity block) {
        block.baseTick();
        if (block.isRemoved()) return;
        ServerLevel level = (ServerLevel) block.level();
        var support = BlockPos.containing(block.getX(), block.getY() - .001, block.getZ());
        if (Math.abs(top(level, support) - block.getY()) < .001
                || Math.abs(top(level, support.below()) - block.getY()) < .001) return;
        block.spawnAtLocation(level, ((Seat) block).oleland$item().copy());
        block.discard();
    }

    public static InteractionResult place(UseOnContext context, DyeColor color) {
        if (!(context.getLevel() instanceof ServerLevel level) || !(level.getServer() instanceof SandboxServer)
                || context.getClickedFace() != Direction.UP || context.getPlayer() == null) return InteractionResult.FAIL;
        var pos = context.getClickedPos();
        double y = top(level, pos);
        if (!Double.isFinite(y) || !context.getPlayer().mayUseItemAt(pos.above(), Direction.UP, context.getItemInHand()))
            return InteractionResult.FAIL;
        var box = new AABB(pos.getX() + .01, y, pos.getZ() + .01, pos.getX() + .99, y + .25, pos.getZ() + .99);
        if (!level.getWorldBorder().isWithinBounds(box)
                || !level.getEntitiesOfClass(FallingBlockEntity.class, box, ViaCushions::seat).isEmpty())
            return InteractionResult.FAIL;
        var seat = new FallingBlockEntity(EntityType.FALLING_BLOCK, level);
        seat.setPos(pos.getX() + .5, y, pos.getZ() + .5);
        seat.setStartPos(seat.blockPosition());
        seat.setNoGravity(true);
        seat.dropItem = false;
        ((Seat) seat).oleland$setup(context.getItemInHand().copyWithCount(1), carpet(color));
        if (!level.addFreshEntity(seat)) return InteractionResult.FAIL;
        context.getItemInHand().consume(1, context.getPlayer());
        return InteractionResult.SUCCESS;
    }
}
