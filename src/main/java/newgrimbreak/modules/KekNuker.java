package newgrimbreak.modules;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.BlockListSetting;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import newgrimbreak.NewGrimBreakAddon;

public class KekNuker extends Module {
    private static final Minecraft mc = Minecraft.getInstance();

    public enum NukerMode {
        Normal,
        Flat
    }

    private enum LayerType {
        Flatten,
        All
    }

    private enum SortMode {
        None,
        Efficient,
        Closest,
        TopDown,
        BottomUp
    }

    private enum Shape {
        Cube,
        Sphere
    }

    private enum ListMode {
        None,
        Whitelist,
        Blacklist
    }

    private enum FlatAxis {
        Auto,
        X,
        Z
    }

    private final SettingGroup sgGeneral = this.settings.getDefaultGroup();
    private final SettingGroup sgFlat = this.settings.createGroup("Flat");
    private final SettingGroup sgRender = this.settings.createGroup("Render");

    private final Setting<NukerMode> nukerMode = this.sgGeneral
        .add(
            new EnumSetting.Builder<NukerMode>()
                .name("nuker-mode")
                .description("Normal mines around you. Flat sweeps the layer at your feet in alternating rows.")
                .defaultValue(NukerMode.Normal)
                .build()
        );

    private final Setting<Double> range = this.sgGeneral
        .add(
            new DoubleSetting.Builder()
                .name("range")
                .description("Block reach for nuking.")
                .defaultValue(5.5)
                .min(2.0)
                .max(12.0)
                .decimalPlaces(1)
                .build()
        );

    private final Setting<Integer> bpt = this.sgGeneral
        .add(
            new IntSetting.Builder()
                .name("blocks-per-tick")
                .description("Maximum blocks to target per tick for instant breaks.")
                .defaultValue(35)
                .min(1)
                .sliderRange(1, 100)
                .build()
        );

    private final Setting<Shape> shape = this.sgGeneral
        .add(
            new EnumSetting.Builder<Shape>()
                .name("shape")
                .description("Area shape for Normal mode.")
                .defaultValue(Shape.Cube)
                .visible(() -> this.nukerMode.get() == NukerMode.Normal)
                .build()
        );

    private final Setting<LayerType> layerType = this.sgGeneral
        .add(
            new EnumSetting.Builder<LayerType>()
                .name("layer-type")
                .description("Flatten ignores blocks below your feet.")
                .defaultValue(LayerType.Flatten)
                .visible(() -> this.nukerMode.get() == NukerMode.Normal)
                .build()
        );

    private final Setting<SortMode> sortMode = this.sgGeneral
        .add(
            new EnumSetting.Builder<SortMode>()
                .name("sort-mode")
                .description("Target order for Normal mode.")
                .defaultValue(SortMode.Efficient)
                .visible(() -> this.nukerMode.get() == NukerMode.Normal)
                .build()
        );

    private final Setting<Boolean> belowFeetLast = this.sgGeneral
        .add(
            new BoolSetting.Builder()
                .name("below-feet-last")
                .description("Mines the blocks directly under you last.")
                .defaultValue(true)
                .build()
        );

    private final Setting<Boolean> avoidSpillingLiquid = this.sgGeneral
        .add(
            new BoolSetting.Builder()
                .name("avoid-spilling-liquid")
                .description("Skips blocks touching a liquid.")
                .defaultValue(true)
                .build()
        );

    private final Setting<ListMode> listMode = this.sgGeneral
        .add(
            new EnumSetting.Builder<ListMode>()
                .name("list-mode")
                .description("How the block lists are used.")
                .defaultValue(ListMode.None)
                .build()
        );

    private final Setting<List<Block>> whitelist = this.sgGeneral
        .add(
            new BlockListSetting.Builder()
                .name("whitelist")
                .description("Only these blocks are mined.")
                .defaultValue(new Block[0])
                .visible(() -> this.listMode.get() == ListMode.Whitelist)
                .build()
        );

    private final Setting<List<Block>> blacklist = this.sgGeneral
        .add(
            new BlockListSetting.Builder()
                .name("blacklist")
                .description("These blocks are skipped.")
                .defaultValue(new Block[0])
                .visible(() -> this.listMode.get() == ListMode.Blacklist)
                .build()
        );

    private final Setting<Integer> flatYOffset = this.sgFlat
        .add(
            new IntSetting.Builder()
                .name("flat-layer-offset")
                .description("Layer Y relative to your feet. -1 is the block under your feet.")
                .defaultValue(-1)
                .min(-8)
                .max(8)
                .sliderRange(-8, 8)
                .visible(() -> this.nukerMode.get() == NukerMode.Flat)
                .build()
        );

    private final Setting<FlatAxis> flatAxis = this.sgFlat
        .add(
            new EnumSetting.Builder<FlatAxis>()
                .name("flat-sweep-axis")
                .description("World axis the rows run along. Auto uses the way you are facing when you enable the module.")
                .defaultValue(FlatAxis.Auto)
                .visible(() -> this.nukerMode.get() == NukerMode.Flat)
                .onChanged(axis -> this.updateFlatAxis())
                .build()
        );

    private final Setting<Boolean> globalRendering = this.sgRender
        .add(
            new BoolSetting.Builder()
                .name("global-rendering")
                .description("Use block map colors.")
                .defaultValue(true)
                .build()
        );

    private final Setting<SettingColor> renderColor = this.sgRender
        .add(
            new meteordevelopment.meteorclient.settings.ColorSetting.Builder()
                .name("color")
                .description("Custom render color.")
                .defaultValue(new SettingColor(0, 255, 255, 255))
                .visible(() -> !this.globalRendering.get())
                .build()
        );

    private final List<BlockPos> blocksToBreak = new ArrayList<>();
    private final Map<BlockPos, Integer> recentBreakAttempts = new HashMap<>();

    private int currentTick;
    private boolean flatSweepX = true;

    public KekNuker() {
        super(NewGrimBreakAddon.CATEGORY, "kek-nuker-port", "Kek Nuker ported from Musheor. Mines blocks in a radius and can sweep a flat layer in alternating rows.");
    }

    @Override
    public void onActivate() {
        this.recentBreakAttempts.clear();
        this.blocksToBreak.clear();
        this.currentTick = 0;
        this.updateFlatAxis();
    }

    @Override
    public void onDeactivate() {
        this.recentBreakAttempts.clear();
        this.blocksToBreak.clear();

        if (KekMine.kekStance != null) {
            KekMine.kekStance.queue.clear();
        }
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) {
            return;
        }

        if (KekMine.isEating()) {
            return;
        }

        this.currentTick++;
        int timeout = KekMine.kekStance != null ? KekMine.kekStance.breakTimeout.get() : 5;
        this.recentBreakAttempts.entrySet().removeIf(
            entry -> mc.level.getBlockState(entry.getKey()).isAir() || this.currentTick - entry.getValue() > timeout
        );

        this.rebuildTargets();

        if (this.blocksToBreak.isEmpty()) {
            return;
        }

        int count = 0;

        for (BlockPos pos : this.blocksToBreak) {
            if (this.recentBreakAttempts.containsKey(pos)) {
                continue;
            }

            BlockState state = mc.level.getBlockState(pos);

            if (KekMine.kekStance != null && KekMine.kekStance.isActive()) {
                Direction dir = closestFace(mc.player.getEyePosition(), pos);
                KekMine.MineContext context = new KekMine.MineContext(pos, state, true);

                if (context.isInstaBreakable) {
                    KekMine.instantKekBlock(pos, dir, false);
                    count++;
                } else {
                    KekMine.kekStance.handleBlockClick(pos, state, dir, false);
                }

                this.recentBreakAttempts.put(pos, this.currentTick);
            } else {
                if (KekMine.kekStance != null) {
                    KekMine.kekStance.swapToBestTool(pos);
                }

                BlockUtils.breakBlock(pos, true);
                count++;
                this.recentBreakAttempts.put(pos, this.currentTick);

                if (!BlockUtils.canInstaBreak(pos)) {
                    break;
                }
            }

            if (count >= this.bpt.get()) {
                break;
            }
        }

        this.resortQueue();
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (mc.player == null || mc.level == null) {
            return;
        }

        for (BlockPos pos : this.blocksToBreak) {
            if (this.globalRendering.get()) {
                Block block = mc.level.getBlockState(pos).getBlock();
                int rgb = block.defaultBlockState().getMapColor(mc.level, pos).col;
                int r = rgb >> 16 & 0xFF;
                int g = rgb >> 8 & 0xFF;
                int b = rgb & 0xFF;
                event.renderer.box(new AABB(pos), new Color(r, g, b, 100), new Color(r, g, b, 200), ShapeMode.Lines, 0);
            } else {
                event.renderer.box(new AABB(pos), this.renderColor.get(), this.renderColor.get(), ShapeMode.Lines, 0);
            }
        }
    }

    private void updateFlatAxis() {
        if (mc.player == null) {
            return;
        }

        Direction facing = mc.player.getDirection();

        this.flatSweepX = switch (this.flatAxis.get()) {
            case Auto -> facing.getAxis() == Direction.Axis.Z;
            case X -> true;
            case Z -> false;
        };
    }

    private void rebuildTargets() {
        this.blocksToBreak.clear();

        if (this.nukerMode.get() == NukerMode.Flat) {
            this.rebuildFlatTargets();
            this.sortFlat(this.blocksToBreak);
        } else {
            this.rebuildNormalTargets();
            this.applySortMode(this.blocksToBreak);
            this.applyBelowFeetLast(this.blocksToBreak);
        }
    }

    private void rebuildNormalTargets() {
        Vec3 eye = mc.player.getEyePosition();
        int blockRadius = (int) Math.ceil(this.range.get());
        double rangeSq = this.range.get() * this.range.get();
        int feetY = mc.player.blockPosition().getY();

        for (int x = -blockRadius; x < blockRadius; x++) {
            for (int y = -blockRadius; y < blockRadius; y++) {
                for (int z = -blockRadius; z < blockRadius; z++) {
                    BlockPos pos = BlockPos.containing(eye.x + x, eye.y + y, eye.z + z);

                    if (this.shape.get() == Shape.Sphere && closestDistanceSq(eye, pos) > rangeSq) {
                        continue;
                    }

                    if (this.layerType.get() == LayerType.Flatten && pos.getY() < feetY) {
                        continue;
                    }

                    if (this.isValidTarget(pos)) {
                        this.blocksToBreak.add(pos);
                    }
                }
            }
        }
    }

    private void rebuildFlatTargets() {
        BlockPos playerPos = mc.player.blockPosition();
        int y = playerPos.getY() + this.flatYOffset.get();
        int blockRadius = (int) Math.ceil(this.range.get());
        double rangeSq = this.range.get() * this.range.get();

        for (int dx = -blockRadius; dx <= blockRadius; dx++) {
            for (int dz = -blockRadius; dz <= blockRadius; dz++) {
                if (dx * dx + dz * dz > rangeSq) {
                    continue;
                }

                BlockPos pos = new BlockPos(playerPos.getX() + dx, y, playerPos.getZ() + dz);

                if (this.isValidTarget(pos)) {
                    this.blocksToBreak.add(pos);
                }
            }
        }
    }

    private boolean isValidTarget(BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);

        if (state.isAir() || !state.getFluidState().isEmpty() || !BlockUtils.canBreak(pos)) {
            return false;
        }

        if (this.avoidSpillingLiquid.get() && this.isLiquidTouching(pos)) {
            return false;
        }

        if (this.listMode.get() == ListMode.Whitelist && !this.whitelist.get().contains(state.getBlock())) {
            return false;
        }

        return this.listMode.get() != ListMode.Blacklist || !this.blacklist.get().contains(state.getBlock());
    }

    private boolean isLiquidTouching(BlockPos pos) {
        for (Direction dir : Direction.values()) {
            if (!mc.level.getFluidState(pos.relative(dir)).isEmpty()) {
                return true;
            }
        }

        return false;
    }

    private void resortQueue() {
        KekMine kekMine = KekMine.kekStance;

        if (kekMine == null || !kekMine.isActive() || kekMine.queue.isEmpty()) {
            return;
        }

        List<BlockPos> queueList = new ArrayList<>(kekMine.queue);

        if (this.nukerMode.get() == NukerMode.Flat) {
            this.sortFlat(queueList);
        } else {
            this.applySortMode(queueList);
        }

        this.applyBelowFeetLast(queueList);

        kekMine.queue.clear();
        kekMine.queue.addAll(queueList);
    }

    private void sortFlat(List<BlockPos> list) {
        if (list.isEmpty()) {
            return;
        }

        boolean sweepX = this.flatSweepX;
        BlockPos playerPos = mc.player.blockPosition();
        int playerRow = sweepX ? playerPos.getZ() : playerPos.getX();
        int playerCol = sweepX ? playerPos.getX() : playerPos.getZ();
        Map<Integer, List<BlockPos>> rows = new HashMap<>();

        for (BlockPos pos : list) {
            int row = sweepX ? pos.getZ() : pos.getX();
            rows.computeIfAbsent(row, key -> new ArrayList<>()).add(pos);
        }

        List<Integer> rowKeys = new ArrayList<>(rows.keySet());
        rowKeys.sort(Comparator.<Integer>comparingInt(row -> Math.abs(row - playerRow)).thenComparingInt(row -> row));

        List<BlockPos> sorted = new ArrayList<>(list.size());
        boolean descending = false;
        boolean firstRow = true;

        for (int row : rowKeys) {
            List<BlockPos> rowList = rows.get(row);
            rowList.sort(Comparator.comparingInt(pos -> sweepX ? pos.getX() : pos.getZ()));

            if (firstRow) {
                int min = sweepX ? rowList.getFirst().getX() : rowList.getFirst().getZ();
                int max = sweepX ? rowList.getLast().getX() : rowList.getLast().getZ();
                descending = playerCol >= (min + max) / 2;
                firstRow = false;
            }

            if (descending) {
                Collections.reverse(rowList);
            }

            sorted.addAll(rowList);
            descending = !descending;
        }

        list.clear();
        list.addAll(sorted);
    }

    private void applySortMode(List<BlockPos> list) {
        switch (this.sortMode.get()) {
            case None -> {
            }
            case Closest -> list.sort(
                Comparator.comparingDouble(pos -> mc.player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5))
            );
            case TopDown -> list.sort(Comparator.comparingInt((BlockPos pos) -> pos.getY()).reversed());
            case BottomUp -> list.sort(Comparator.comparingInt(BlockPos::getY));
            case Efficient -> this.sortEfficient(list);
        }
    }

    private void sortEfficient(List<BlockPos> list) {
        Map<BlockPos, EfficiencyKey> keys = new HashMap<>();

        for (BlockPos pos : list) {
            BlockState state = mc.level.getBlockState(pos);
            boolean toolMatch = KekMine.heldToolEffectiveFor(state);
            KekMine.MineContext context = new KekMine.MineContext(pos, state, true);
            keys.put(pos, new EfficiencyKey(toolMatch, context.isInstaBreakable, context.perTickDelta()));
        }

        list.sort(
            Comparator.<BlockPos>comparingInt(pos -> keys.get(pos).insta() ? 0 : 1)
                .thenComparingInt(pos -> keys.get(pos).toolMatch() ? 0 : 1)
                .thenComparingDouble(pos -> -keys.get(pos).delta())
        );
    }

    private void applyBelowFeetLast(List<BlockPos> list) {
        if (!this.belowFeetLast.get()) {
            return;
        }

        BlockPos playerPos = mc.player.blockPosition();
        List<BlockPos> below = new ArrayList<>();

        for (BlockPos pos : list) {
            if (pos.getX() == playerPos.getX() && pos.getZ() == playerPos.getZ() && pos.getY() < playerPos.getY()) {
                below.add(pos);
            }
        }

        if (below.isEmpty()) {
            return;
        }

        below.sort(Comparator.comparingInt((BlockPos pos) -> pos.getY()).reversed());
        list.removeAll(below);
        list.addAll(below);
    }

    private static Direction closestFace(Vec3 eye, BlockPos pos) {
        Direction best = null;
        double bestDist = Double.MAX_VALUE;

        for (Direction dir : Direction.values()) {
            Vec3 face = Vec3.atCenterOf(pos).add(
                dir.getStepX() * 0.5,
                dir.getStepY() * 0.5,
                dir.getStepZ() * 0.5
            );
            double dist = eye.distanceToSqr(face);

            if (dist < bestDist) {
                bestDist = dist;
                best = dir;
            }
        }

        return best != null ? best : Direction.UP;
    }

    private static double closestDistanceSq(Vec3 eye, BlockPos pos) {
        double dx = Math.max(Math.max(pos.getX() - eye.x, 0.0), eye.x - (pos.getX() + 1.0));
        double dy = Math.max(Math.max(pos.getY() - eye.y, 0.0), eye.y - (pos.getY() + 1.0));
        double dz = Math.max(Math.max(pos.getZ() - eye.z, 0.0), eye.z - (pos.getZ() + 1.0));
        return dx * dx + dy * dy + dz * dz;
    }

    private record EfficiencyKey(boolean toolMatch, boolean insta, double delta) {
    }
}
