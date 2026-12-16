package newgrimbreak.modules;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.pathing.IPathManager;
import meteordevelopment.meteorclient.pathing.NopPathManager;
import meteordevelopment.meteorclient.pathing.PathManagers;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.BlockListSetting;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.entity.Target;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.player.SwingMode;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import newgrimbreak.NewGrimBreakAddon;
import newgrimbreak.compat.LitematicaCompat;

public class KekNuker extends Module {
    private static final Minecraft mc = Minecraft.getInstance();

    public enum NukerMode {
        Normal,
        Flat,
        Litematica
    }

    private enum LayerType {
        Flatten,
        All,
        LitematicaLayers
    }

    private enum SortMode {
        None,
        Efficient,
        Closest,
        Furthest,
        TopDown,
        BottomUp,
        FlatFromRight,
        FlatFromLeft,
        FlatFromFront,
        FlatFromBack;

        private boolean isFlatSchem() {
            return this == FlatFromRight || this == FlatFromLeft || this == FlatFromFront || this == FlatFromBack;
        }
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
    private final SettingGroup sgPathfind = this.settings.createGroup("Pathfind");
    private final SettingGroup sgFlat = this.settings.createGroup("Flat");
    private final SettingGroup sgAura = this.settings.createGroup("Kill Aura");
    private final SettingGroup sgRender = this.settings.createGroup("Render");

    private final Setting<NukerMode> nukerMode = this.sgGeneral
        .add(
            new EnumSetting.Builder<NukerMode>()
                .name("nuker-mode")
                .description("Normal mines around you. Flat sweeps one layer at your feet. Litematica mines blocks that differ from the loaded schematic.")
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
                .description("Flatten ignores blocks below your feet. LitematicaLayers only mines inside the Litematica render layer.")
                .defaultValue(LayerType.Flatten)
                .visible(() -> this.nukerMode.get() != NukerMode.Flat)
                .build()
        );

    private final Setting<Boolean> pathfind = this.sgPathfind
        .add(
            new BoolSetting.Builder()
                .name("auto-pathfind")
                .description("Automatically pathfinds when no blocks are in range. Forced on while a flat schem sort mode is selected.")
                .defaultValue(false)
                .build()
        );

    private final Setting<Integer> pathfindChunkRange = this.sgPathfind
        .add(
            new IntSetting.Builder()
                .name("pathfind-chunk-range")
                .description("Maximum range in chunks the pathfinder can scan for more blocks to break.")
                .defaultValue(4)
                .min(0)
                .sliderMax(8)
                .build()
        );

    private final Setting<Integer> chunksPerTick = this.sgPathfind
        .add(
            new IntSetting.Builder()
                .name("chunks-per-tick")
                .description("How many chunks to scan per tick when searching for more blocks.")
                .defaultValue(2)
                .min(1)
                .sliderMax(8)
                .build()
        );

    private final Setting<Boolean> debugSplit = this.sgPathfind
        .add(
            new BoolSetting.Builder()
                .name("debug-split")
                .description("Prints flat-schem split info to chat.")
                .defaultValue(false)
                .build()
        );

    private final Setting<SortMode> sortMode = this.sgGeneral
        .add(
            new EnumSetting.Builder<SortMode>()
                .name("sort-mode")
                .description("Target order. Flat schem modes sort Litematica targets in rows from the chosen side and force pathfinding.")
                .defaultValue(SortMode.Efficient)
                .onChanged(mode -> {
                    this.resetFlatSplit();

                    if (!mode.isFlatSchem()) {
                        return;
                    }

                    this.captureFlatDirection();
                    this.pathfind.set(true);

                    if (LitematicaCompat.isLoaded() && this.nukerMode.get() != NukerMode.Litematica) {
                        this.nukerMode.set(NukerMode.Litematica);
                    }
                })
                .build()
        );

    private final Setting<Boolean> flatSkipRow = this.sgGeneral
        .add(
            new BoolSetting.Builder()
                .name("skip-standing-row")
                .description("Flat schem sorts do not mine the row you are standing on; it gets mined after you path to the next row.")
                .defaultValue(true)
                .visible(() -> this.sortMode.get().isFlatSchem())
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

    private final Setting<Boolean> ignoreAir = this.sgGeneral
        .add(
            new BoolSetting.Builder()
                .name("ignore-air")
                .description("Ignores air blocks in the schematic.")
                .defaultValue(false)
                .visible(() -> LitematicaCompat.isLoaded() && this.nukerMode.get() == NukerMode.Litematica)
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

    private final Setting<Boolean> killAura = this.sgAura
        .add(
            new BoolSetting.Builder()
                .name("kill-aura")
                .description("Attacks any mob in range. Never attacks players.")
                .defaultValue(false)
                .build()
        );

    private final Setting<Double> auraRange = this.sgAura
        .add(
            new DoubleSetting.Builder()
                .name("kill-aura-range")
                .description("Attack range for kill aura.")
                .defaultValue(3.5)
                .min(1.0)
                .max(6.0)
                .decimalPlaces(1)
                .visible(() -> this.killAura.get())
                .build()
        );

    private final Setting<Boolean> auraRotate = this.sgAura
        .add(
            new BoolSetting.Builder()
                .name("kill-aura-rotate")
                .description("Rotates to the target before attacking.")
                .defaultValue(true)
                .visible(() -> this.killAura.get())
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

    private final List<BlockPos> nukerPositions = new ArrayList<>();
    private final List<BlockPos> blocksToBreak = new ArrayList<>();
    private final Map<BlockPos, Integer> recentBreakAttempts = new HashMap<>();

    private int currentTick;
    private boolean flatSweepX = true;
    private Direction flatForward = Direction.NORTH;
    private Direction flatRight = Direction.EAST;
    private int flatSplit;
    private boolean flatSplitCaptured;
    private int flatActiveHalf = 1;
    private int flatScanCooldown;
    private boolean halfSwitchTried;
    private boolean halfCrossing;

    private int chunkScanRadius = -1;
    private int chunkScanRingIndex;
    private BlockPos chunkScanGoal;
    private BlockPos chunkScanRingBest;
    private boolean wasBreaking;

    public KekNuker() {
        super(NewGrimBreakAddon.CATEGORY, "kek-nuker-port", "Kek Nuker ported from Musheor. Mines blocks in a radius, a flat layer, or wrong Litematica blocks with row-based sorting and pathfinding.");
    }

    @Override
    public void onActivate() {
        this.recentBreakAttempts.clear();
        this.nukerPositions.clear();
        this.blocksToBreak.clear();
        this.currentTick = 0;
        this.wasBreaking = false;
        this.resetPathfinding();
        this.captureFlatDirection();
        this.resetFlatSplit();
        this.updateFlatAxis();
    }

    @Override
    public void onDeactivate() {
        this.nukerPositions.clear();
        this.blocksToBreak.clear();

        if (KekMine.kekStance != null) {
            KekMine.kekStance.queue.clear();
        }

        this.resetPathfinding();

        if (this.isPathfindEnabled()) {
            this.cancelPathing();
        }
    }

    @Override
    public String getInfoString() {
        SortMode mode = this.sortMode.get();

        if (!mode.isFlatSchem() || !this.flatSplitCaptured) {
            return null;
        }

        if (this.halfCrossing) {
            return "crossing";
        }

        boolean first = this.flatActiveHalf == 1;
        String side;

        if (mode == SortMode.FlatFromRight || mode == SortMode.FlatFromLeft) {
            side = first == (mode == SortMode.FlatFromRight) ? "right" : "left";
        } else {
            side = first == (mode == SortMode.FlatFromFront) ? "front" : "back";
        }

        return side + " @" + this.flatSplit;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) {
            return;
        }

        if (this.tickKillAura()) {
            if (KekMine.kekStance != null) {
                KekMine.kekStance.queue.clear();
            }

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

        if (this.nukerMode.get() == NukerMode.Litematica && !LitematicaCompat.isLoaded()) {
            this.warning("Litematica is not installed. Install Litematica or switch to another mode.");
            this.toggle();
            return;
        }

        this.rebuildTargets();

        if (this.blocksToBreak.isEmpty() && this.isPathfindEnabled()) {
            this.tickPathfinding();
        }

        if (!this.blocksToBreak.isEmpty()) {
            this.wasBreaking = true;
            this.mineTargets();
            this.resortQueue();
        }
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

    private boolean tickKillAura() {
        if (!this.killAura.get()) {
            return false;
        }

        Mob target = null;
        double bestDist = Double.MAX_VALUE;

        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof Mob mob) || !mob.isAlive() || mob.isRemoved() || mob.isInvulnerable()) {
                continue;
            }

            AABB hitbox = mob.getBoundingBox();

            if (!PlayerUtils.isWithin(
                Mth.clamp(mc.player.getX(), hitbox.minX, hitbox.maxX),
                Mth.clamp(mc.player.getY(), hitbox.minY, hitbox.maxY),
                Mth.clamp(mc.player.getZ(), hitbox.minZ, hitbox.maxZ),
                this.auraRange.get()
            )) {
                continue;
            }

            double dist = mc.player.distanceToSqr(mob);

            if (dist < bestDist) {
                bestDist = dist;
                target = mob;
            }
        }

        if (target == null) {
            return false;
        }

        if (this.auraRotate.get()) {
            Rotations.rotate(Rotations.getYaw(target), Rotations.getPitch(target, Target.Body));
        }

        if (mc.player.getAttackStrengthScale(0.5f) >= 1.0f) {
            mc.gameMode.attack(mc.player, target);
            SwingMode.Both.attackSwing(InteractionHand.MAIN_HAND);
        }

        return true;
    }

    private void rebuildTargets() {
        this.nukerPositions.clear();
        this.blocksToBreak.clear();

        switch (this.nukerMode.get()) {
            case Normal -> this.nukerPositions.addAll(getRadius(this.shape.get(), this.range.get()));
            case Flat -> this.addFlatPositions();
            case Litematica -> {
                if (LitematicaCompat.isLoaded()) {
                    this.nukerPositions.addAll(
                        LitematicaCompat.get().getWrongSchematicBlocks(this.range.get(), this.ignoreAir.get())
                    );
                }
            }
        }

        if (this.sortMode.get().isFlatSchem() && !this.flatSplitCaptured) {
            this.captureFlatSplit();
        }

        Vec3 eye = mc.player.getEyePosition();
        double rangeSq = this.range.get() * this.range.get();

        for (BlockPos pos : this.nukerPositions) {
            BlockState state = mc.level.getBlockState(pos);

            if (state.isAir() || !state.getFluidState().isEmpty() || !BlockUtils.canBreak(pos)) {
                continue;
            }

            if (!this.applyLayerFilter(pos)) {
                continue;
            }

            if (this.avoidSpillingLiquid.get() && this.isLiquidTouching(pos)) {
                continue;
            }

            if (!this.applyListFilter(state)) {
                continue;
            }

            if (closestDistanceSq(eye, pos) > rangeSq) {
                continue;
            }

            if (this.isFlatSchemFiltered(pos)) {
                continue;
            }

            this.blocksToBreak.add(pos);
        }

        if (this.sortMode.get().isFlatSchem() && !this.blocksToBreak.isEmpty()) {
            this.keepCurrentFlatRow();
        }

        if (this.nukerMode.get() == NukerMode.Flat) {
            this.sortFlat(this.blocksToBreak);
        } else {
            this.applySortMode(this.blocksToBreak);
        }

        this.applyBelowFeetLast(this.blocksToBreak);
    }

    private void keepCurrentFlatRow() {
        if (!this.flatSplitCaptured || this.halfCrossing) {
            return;
        }

        Direction progress = this.flatProgressDirection();
        boolean activeHigh = this.flatActiveHalf == 1 ? this.firstHalfIsHigh() : !this.firstHalfIsHigh();
        int extreme = activeHigh ? Integer.MIN_VALUE : Integer.MAX_VALUE;

        for (BlockPos pos : this.blocksToBreak) {
            int proj = this.projection(pos, progress);

            if (activeHigh ? proj > extreme : proj < extreme) {
                extreme = proj;
            }
        }

        int bestProj = extreme;
        this.blocksToBreak.removeIf(pos -> this.projection(pos, progress) != bestProj);
    }

    private void addFlatPositions() {
        BlockPos playerPos = mc.player.blockPosition();
        int y = playerPos.getY() + this.flatYOffset.get();
        int blockRadius = (int) Math.ceil(this.range.get());
        double rangeSq = this.range.get() * this.range.get();

        for (int dx = -blockRadius; dx <= blockRadius; dx++) {
            for (int dz = -blockRadius; dz <= blockRadius; dz++) {
                if (dx * dx + dz * dz > rangeSq) {
                    continue;
                }

                this.nukerPositions.add(new BlockPos(playerPos.getX() + dx, y, playerPos.getZ() + dz));
            }
        }
    }

    private void mineTargets() {
        Vec3 eye = mc.player.getEyePosition();
        boolean kekMineActive = KekMine.kekStance != null && KekMine.kekStance.isActive();
        int count = 0;

        for (BlockPos pos : this.blocksToBreak) {
            if (this.recentBreakAttempts.containsKey(pos)) {
                continue;
            }

            BlockState state = mc.level.getBlockState(pos);
            Direction face = closestFace(eye, pos);

            if (kekMineActive) {
                if (!KekMine.kekStance.canBreak()) {
                    KekMine.MineContext context = new KekMine.MineContext(pos, state, true);

                    if (context.isInstaBreakable) {
                        KekMine.instantKekBlock(pos, face, false);
                        count++;
                    } else {
                        KekMine.kekStance.handleBlockClick(pos, state, face, false);
                    }

                    this.recentBreakAttempts.put(pos, this.currentTick);
                }
            } else {
                if (KekMine.kekStance != null) {
                    KekMine.kekStance.swapToBestTool(pos);
                }

                BlockUtils.breakBlock(pos, true);
                count++;

                if (!BlockUtils.canInstaBreak(pos)) {
                    break;
                }
            }

            if (count >= this.bpt.get()) {
                break;
            }
        }
    }

    private void resortQueue() {
        if (KekMine.kekStance == null || !KekMine.kekStance.isActive() || KekMine.kekStance.queue.isEmpty()) {
            return;
        }

        List<BlockPos> queueList = new ArrayList<>(KekMine.kekStance.queue);

        if (this.nukerMode.get() == NukerMode.Flat) {
            this.sortFlat(queueList);
        } else {
            this.applySortMode(queueList);
        }

        this.applyBelowFeetLast(queueList);

        if (this.sortMode.get().isFlatSchem()) {
            queueList.removeIf(this::isFlatSchemFiltered);
        }

        KekMine.kekStance.queue.clear();
        KekMine.kekStance.queue.addAll(queueList);
    }

    private boolean isPathfindEnabled() {
        return this.pathfind.get() || this.sortMode.get().isFlatSchem();
    }

    private boolean isPathfindingAvailable() {
        return !(PathManagers.get() instanceof NopPathManager);
    }

    private void tickPathfinding() {
        if (!this.isPathfindingAvailable()) {
            return;
        }

        if (this.wasBreaking) {
            this.wasBreaking = false;
            this.resetPathfinding();
        }

        if (this.sortMode.get().isFlatSchem() && this.nukerMode.get() == NukerMode.Litematica) {
            this.tickFlatSchemPathfinding();
            return;
        }

        if (this.chunkScanGoal != null) {
            if (closestDistanceSq(mc.player.getEyePosition(), this.chunkScanGoal) <= this.range.get() * this.range.get()) {
                this.cancelPathing();
                this.chunkScanGoal = null;
                this.chunkScanRingBest = null;
                this.chunkScanRadius = 0;
                this.chunkScanRingIndex = 0;

                if (this.halfCrossing) {
                    this.halfCrossing = false;
                    this.flatActiveHalf = -1;

                    if (this.debugSplit.get()) {
                        this.info("crossed, now sweeping second half");
                    }
                }
            } else if (!PathManagers.get().isPathing()) {
                BlockPos standPos = this.findStandingPosForCandidate(this.chunkScanGoal);

                if (standPos == null) {
                    this.chunkScanGoal = null;
                    this.chunkScanRingBest = null;
                } else {
                    this.pathNear(standPos);
                }
            }

            return;
        }

        if (this.chunkScanRadius == -1) {
            this.chunkScanRadius = 0;
            this.chunkScanRingIndex = 0;
        }

        int maxChunkRadius = this.pathfindChunkRange.get();

        if (this.chunkScanRadius > maxChunkRadius) {
            this.handleHalfExhaustion();
            return;
        }

        ChunkPos playerChunk = mc.player.chunkPosition();

        for (int i = 0; i < this.chunksPerTick.get() && this.chunkScanRadius <= maxChunkRadius && this.chunkScanGoal == null; i++) {
            ChunkPos toScan = this.getChunkInRing(playerChunk, this.chunkScanRadius, this.chunkScanRingIndex);
            BlockPos candidate = this.scanChunkForBreakTarget(toScan);

            if (candidate != null
                && (this.chunkScanRingBest == null || this.distanceSq(candidate) < this.distanceSq(this.chunkScanRingBest))) {
                this.chunkScanRingBest = candidate;
            }

            int ringSize = this.chunkScanRadius == 0 ? 1 : 8 * this.chunkScanRadius;
            this.chunkScanRingIndex++;

            if (this.chunkScanRingIndex >= ringSize) {
                this.chunkScanRingIndex = 0;
                this.chunkScanRadius++;

                if (this.chunkScanRingBest != null) {
                    BlockPos standPos = this.findStandingPosForCandidate(this.chunkScanRingBest);

                    if (standPos != null) {
                        this.chunkScanGoal = this.chunkScanRingBest;
                        this.pathNear(standPos);
                    }

                    this.chunkScanRingBest = null;
                }
            }
        }
    }

    private BlockPos scanChunkForBreakTarget(ChunkPos chunk) {
        if (mc.level == null || mc.player == null) {
            return null;
        }

        if (!mc.level.hasChunk(chunk.x(), chunk.z())) {
            return null;
        }

        int minX = chunk.getMinBlockX();
        int maxX = chunk.getMaxBlockX();
        int minZ = chunk.getMinBlockZ();
        int maxZ = chunk.getMaxBlockZ();
        double px = mc.player.getX();
        double py = mc.player.getY();
        double pz = mc.player.getZ();
        BlockPos closest = null;
        double closestDist = Double.MAX_VALUE;

        if (this.nukerMode.get() == NukerMode.Litematica) {
            if (!LitematicaCompat.isLoaded()) {
                return null;
            }

            int minY = mc.level.getMinY();
            int maxY = mc.level.getMinY() + mc.level.getHeight() - 1;
            List<BlockPos> candidates = LitematicaCompat.get()
                .getWrongBlocksInBox(
                    new BlockPos(minX, minY, minZ),
                    new BlockPos(maxX, maxY, maxZ),
                    this.ignoreAir.get(),
                    64
                );

            for (BlockPos pos : candidates) {
                BlockState state = mc.level.getBlockState(pos);

                if (state.isAir() || !state.getFluidState().isEmpty() || !BlockUtils.canBreak(pos)) {
                    continue;
                }

                if (!this.applyLayerFilter(pos)
                    || this.avoidSpillingLiquid.get() && this.isLiquidTouching(pos)
                    || !this.applyListFilter(state)
                    || this.isFlatSchemFiltered(pos)
                    || !this.hasGroundBelow(pos, 8)) {
                    continue;
                }

                double dist = pos.distToLowCornerSqr(px, py, pz);

                if (dist < closestDist) {
                    closestDist = dist;
                    closest = pos;
                }
            }

            return closest;
        }

        int feetY = mc.player.blockPosition().getY();
        int r = (int) Math.ceil(this.range.get());
        int minY;
        int maxY;

        if (this.nukerMode.get() == NukerMode.Flat) {
            minY = feetY + this.flatYOffset.get();
            maxY = minY;
        } else {
            minY = this.layerType.get() == LayerType.Flatten ? feetY : Math.max(mc.level.getMinY(), feetY - r);
            maxY = Math.min(mc.level.getMinY() + mc.level.getHeight() - 1, feetY + r);
        }

        MutableBlockPos mpos = new MutableBlockPos();

        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = minY; y <= maxY; y++) {
                    mpos.set(x, y, z);
                    BlockState state = mc.level.getBlockState(mpos);

                    if (state.isAir() || !state.getFluidState().isEmpty() || !BlockUtils.canBreak(mpos)) {
                        continue;
                    }

                    if (this.avoidSpillingLiquid.get() && this.isLiquidTouching(mpos)) {
                        continue;
                    }

                    if (!this.applyLayerFilter(mpos)
                        || !this.applyListFilter(state)
                        || this.isFlatSchemFiltered(mpos)
                        || !this.hasGroundBelow(mpos, 8)) {
                        continue;
                    }

                    double dist = mpos.distToLowCornerSqr(px, py, pz);

                    if (dist < closestDist) {
                        closestDist = dist;
                        closest = mpos.immutable();
                    }
                }
            }
        }

        return closest;
    }

    private BlockPos findStandingPosForCandidate(BlockPos candidate) {
        int playerY = mc.player.getBlockY();
        int r = (int) Math.ceil(this.range.get());
        double rangeSq = this.range.get() * this.range.get();
        int dy = playerY - candidate.getY();

        if (dy * dy > rangeSq) {
            return null;
        }

        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        MutableBlockPos standMut = new MutableBlockPos();
        MutableBlockPos groundMut = new MutableBlockPos();

        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                if (dx * dx + dy * dy + dz * dz > rangeSq) {
                    continue;
                }

                int sx = candidate.getX() + dx;
                int sz = candidate.getZ() + dz;
                groundMut.set(sx, playerY - 1, sz);
                BlockState ground = mc.level.getBlockState(groundMut);

                if (!ground.isAir() && ground.getFluidState().isEmpty()) {
                    standMut.set(sx, playerY, sz);
                    double dist = standMut.distSqr(candidate);

                    if (dist < bestDist) {
                        bestDist = dist;
                        best = standMut.immutable();
                    }
                }
            }
        }

        return best;
    }

    private boolean hasGroundBelow(BlockPos pos, int depth) {
        int bottom = mc.level.getMinY();

        for (int dy = 1; dy <= depth; dy++) {
            int y = pos.getY() - dy;

            if (y <= bottom) {
                break;
            }

            BlockState state = mc.level.getBlockState(new BlockPos(pos.getX(), y, pos.getZ()));

            if (!state.isAir() && state.getFluidState().isEmpty()) {
                return true;
            }
        }

        return false;
    }

    private boolean applyLayerFilter(BlockPos pos) {
        if (this.nukerMode.get() == NukerMode.Flat) {
            return true;
        }

        if (this.nukerMode.get() == NukerMode.Litematica
            && this.sortMode.get().isFlatSchem()
            && this.layerType.get() == LayerType.Flatten) {
            return true;
        }

        return switch (this.layerType.get()) {
            case Flatten -> pos.getY() >= mc.player.blockPosition().getY();
            case All -> true;
            case LitematicaLayers ->
                !LitematicaCompat.isLoaded() || LitematicaCompat.get().isPositionInRenderLayer(pos);
        };
    }

    private boolean applyListFilter(BlockState state) {
        return switch (this.listMode.get()) {
            case Whitelist -> this.whitelist.get().contains(state.getBlock());
            case Blacklist -> !this.blacklist.get().contains(state.getBlock());
            case None -> true;
        };
    }

    private boolean isFlatSchemFiltered(BlockPos pos) {
        if (!this.sortMode.get().isFlatSchem()) {
            return false;
        }

        if (this.halfCrossing) {
            return true;
        }

        if (!this.isInActiveHalf(pos)) {
            return true;
        }

        if (!this.flatSkipRow.get()) {
            return false;
        }

        Direction progress = this.flatProgressDirection();
        return this.projection(pos, progress) == this.projection(mc.player.blockPosition(), progress);
    }

    private boolean isInActiveHalf(BlockPos pos) {
        if (!this.flatSplitCaptured) {
            return true;
        }

        boolean high = this.projection(pos, this.flatProgressDirection()) >= this.flatSplit;
        boolean wantHigh = this.flatActiveHalf == 1 ? this.firstHalfIsHigh() : !this.firstHalfIsHigh();
        return high == wantHigh;
    }

    private boolean firstHalfIsHigh() {
        SortMode mode = this.sortMode.get();
        return mode == SortMode.FlatFromRight || mode == SortMode.FlatFromFront;
    }

    private void captureFlatSplit() {
        if (mc.player == null) {
            return;
        }

        Direction progress = this.flatProgressDirection();
        this.flatSplit = this.projection(mc.player.blockPosition(), progress);
        this.flatSplitCaptured = true;

        if (this.debugSplit.get()) {
            this.info("split=%d dir=%s mode=%s (player-relative)", this.flatSplit, progress.getSerializedName(), this.sortMode.get().name());
        }
    }

    private void resetFlatSplit() {
        this.flatSplit = 0;
        this.flatSplitCaptured = false;
        this.flatActiveHalf = 1;
        this.halfSwitchTried = false;
        this.halfCrossing = false;
        this.flatScanCooldown = 0;
    }

    private void handleHalfExhaustion() {
        if (!this.sortMode.get().isFlatSchem() || this.flatActiveHalf != 1 || this.halfSwitchTried) {
            return;
        }

        this.halfSwitchTried = true;
        BlockPos target = this.findSecondHalfEdgeTarget();

        if (target == null) {
            if (this.debugSplit.get()) {
                this.info("second half: no target found");
            }

            return;
        }

        BlockPos standPos = this.findStandingPosForCandidate(target);

        if (standPos == null) {
            if (this.debugSplit.get()) {
                this.info("second half: no standing pos, switching immediately");
            }

            this.flatActiveHalf = -1;
            this.chunkScanRadius = 0;
            this.chunkScanRingIndex = 0;
            this.chunkScanRingBest = null;
            return;
        }

        if (this.debugSplit.get()) {
            this.info("crossing to %s", target.toShortString());
        }

        this.halfCrossing = true;
        this.chunkScanRadius = 0;
        this.chunkScanRingIndex = 0;
        this.chunkScanRingBest = null;
        this.chunkScanGoal = target;
        this.pathNear(standPos);
    }

    private void tickFlatSchemPathfinding() {
        if (this.chunkScanGoal != null) {
            if (closestDistanceSq(mc.player.getEyePosition(), this.chunkScanGoal) <= this.range.get() * this.range.get()) {
                this.cancelPathing();
                this.chunkScanGoal = null;
                this.chunkScanRingBest = null;

                if (this.halfCrossing) {
                    this.halfCrossing = false;
                    this.flatActiveHalf = -1;

                    if (this.debugSplit.get()) {
                        this.info("crossed, now sweeping second half");
                    }
                }
            } else if (!PathManagers.get().isPathing()) {
                BlockPos standPos = this.findStandingPosForCandidate(this.chunkScanGoal);

                if (standPos == null) {
                    this.chunkScanGoal = null;
                } else {
                    this.pathNear(standPos);
                }
            }

            return;
        }

        if (this.flatScanCooldown > 0) {
            this.flatScanCooldown--;
            return;
        }

        this.flatScanCooldown = 10;

        boolean activeHigh = this.flatActiveHalf == 1 ? this.firstHalfIsHigh() : !this.firstHalfIsHigh();
        BlockPos target = this.findHalfEdgeTarget(activeHigh);

        if (target != null) {
            BlockPos standPos = this.findStandingPosForCandidate(target);

            if (standPos != null) {
                this.chunkScanGoal = target;
                this.pathNear(standPos);
            }

            return;
        }

        if (this.flatActiveHalf == 1 && !this.halfSwitchTried) {
            this.handleHalfExhaustion();
        }
    }

    private BlockPos findSecondHalfEdgeTarget() {
        if (!this.flatSplitCaptured) {
            return null;
        }

        return this.findHalfEdgeTarget(!this.firstHalfIsHigh());
    }

    private BlockPos findHalfEdgeTarget(boolean high) {
        List<BlockPos> candidates = this.getFlatSchemCandidates();

        if (candidates.isEmpty()) {
            return null;
        }

        Direction progress = this.flatProgressDirection();
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        int bestProj = high ? Integer.MIN_VALUE : Integer.MAX_VALUE;
        int px = mc.player.getBlockX();
        int py = mc.player.getBlockY();
        int pz = mc.player.getBlockZ();

        for (BlockPos pos : candidates) {
            int proj = this.projection(pos, progress);

            if ((proj >= this.flatSplit) != high) {
                continue;
            }

            BlockState state = mc.level.getBlockState(pos);

            if (state.isAir() || !state.getFluidState().isEmpty() || !BlockUtils.canBreak(pos)) {
                continue;
            }

            if (!this.applyLayerFilter(pos)
                || this.avoidSpillingLiquid.get() && this.isLiquidTouching(pos)
                || !this.applyListFilter(state)
                || !this.hasGroundBelow(pos, 8)) {
                continue;
            }

            double dist = pos.distToLowCornerSqr(px, py, pz);
            boolean moreOuter = high ? proj > bestProj : proj < bestProj;

            if (moreOuter || proj == bestProj && dist < bestDist) {
                bestProj = proj;
                bestDist = dist;
                best = pos;
            }
        }

        return best;
    }

    private List<BlockPos> getFlatSchemCandidates() {
        if (!LitematicaCompat.isLoaded() || mc.player == null || mc.level == null) {
            return Collections.emptyList();
        }

        int scanRadius = (this.pathfindChunkRange.get() + 2) * 16;
        int px = mc.player.getBlockX();
        int py = mc.player.getBlockY();
        int pz = mc.player.getBlockZ();
        int minY = Math.max(mc.level.getMinY(), py - 48);
        int maxY = Math.min(mc.level.getMinY() + mc.level.getHeight() - 1, py + 48);

        return LitematicaCompat.get()
            .getWrongBlocksInBox(
                new BlockPos(px - scanRadius, minY, pz - scanRadius),
                new BlockPos(px + scanRadius, maxY, pz + scanRadius),
                this.ignoreAir.get(),
                65536
            );
    }

    private Direction flatProgressDirection() {
        SortMode mode = this.sortMode.get();
        return mode == SortMode.FlatFromRight || mode == SortMode.FlatFromLeft ? this.flatRight : this.flatForward;
    }

    private int projection(BlockPos pos, Direction direction) {
        return pos.getX() * direction.getStepX() + pos.getZ() * direction.getStepZ();
    }

    private void captureFlatDirection() {
        if (mc.player == null) {
            return;
        }

        Direction facing = mc.player.getDirection();
        this.flatForward = facing;
        this.flatRight = facing.getClockWise();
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

    private ChunkPos getChunkInRing(ChunkPos center, int radius, int index) {
        if (radius == 0) {
            return center;
        }

        int cx = center.x();
        int cz = center.z();

        if (index < 2 * radius + 1) {
            return new ChunkPos(cx - radius + index, cz - radius);
        }

        index -= 2 * radius + 1;

        if (index < 2 * radius) {
            return new ChunkPos(cx + radius, cz - radius + 1 + index);
        }

        index -= 2 * radius;

        if (index < 2 * radius) {
            return new ChunkPos(cx + radius - 1 - index, cz + radius);
        }

        index -= 2 * radius;
        return new ChunkPos(cx - radius, cz + radius - 1 - index);
    }

    private double distanceSq(BlockPos pos) {
        return mc.player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
    }

    private void pathNear(BlockPos pos) {
        if (this.isPathfindingAvailable()) {
            PathManagers.get().moveTo(pos);
        }
    }

    private void cancelPathing() {
        IPathManager pathManager = PathManagers.get();

        if (this.isPathfindingAvailable() && pathManager.isPathing()) {
            pathManager.stop();
        }
    }

    private void resetPathfinding() {
        this.chunkScanRadius = -1;
        this.chunkScanRingIndex = 0;
        this.chunkScanGoal = null;
        this.chunkScanRingBest = null;
        this.flatScanCooldown = 0;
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

    private void sortFlatSchem(List<BlockPos> list) {
        if (list.isEmpty()) {
            return;
        }

        SortMode mode = this.sortMode.get();
        boolean progressIsRight = mode == SortMode.FlatFromRight || mode == SortMode.FlatFromLeft;
        Direction progress = progressIsRight ? this.flatRight : this.flatForward;
        Direction rowAxis = progressIsRight ? this.flatForward : this.flatRight;
        boolean ascending = (mode == SortMode.FlatFromLeft || mode == SortMode.FlatFromBack) != (this.flatActiveHalf == -1);
        Map<Integer, List<BlockPos>> rows = new HashMap<>();

        for (BlockPos pos : list) {
            rows.computeIfAbsent(this.projection(pos, progress), key -> new ArrayList<>()).add(pos);
        }

        List<Integer> rowKeys = new ArrayList<>(rows.keySet());
        rowKeys.sort(ascending ? Comparator.naturalOrder() : Comparator.reverseOrder());

        List<BlockPos> sorted = new ArrayList<>(list.size());
        boolean reverse = false;

        for (int row : rowKeys) {
            List<BlockPos> rowList = rows.get(row);
            rowList.sort(Comparator.comparingInt(pos -> this.projection(pos, rowAxis)));

            if (reverse) {
                Collections.reverse(rowList);
            }

            sorted.addAll(rowList);
            reverse = !reverse;
        }

        list.clear();
        list.addAll(sorted);
    }

    private void applySortMode(List<BlockPos> list) {
        switch (this.sortMode.get()) {
            case None -> {
            }
            case Efficient -> this.sortEfficient(list);
            case Closest -> list.sort(
                Comparator.comparingDouble(pos -> mc.player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5))
            );
            case Furthest -> list.sort(
                Comparator.comparingDouble((BlockPos pos) -> -mc.player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5))
            );
            case TopDown -> list.sort(Comparator.comparingInt((BlockPos pos) -> pos.getY()).reversed());
            case BottomUp -> list.sort(Comparator.comparingInt(BlockPos::getY));
            case FlatFromRight, FlatFromLeft, FlatFromFront, FlatFromBack -> this.sortFlatSchem(list);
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

    private boolean isLiquidTouching(BlockPos pos) {
        for (Direction dir : Direction.values()) {
            if (dir != Direction.DOWN && !mc.level.getFluidState(pos.relative(dir)).isEmpty()) {
                return true;
            }
        }

        return false;
    }

    private static List<BlockPos> getRadius(Shape shape, double radius) {
        List<BlockPos> positions = new ArrayList<>();
        Vec3 eyePos = mc.player.getEyePosition();
        int blockRadius = (int) Math.ceil(radius);

        for (int x = -blockRadius; x < blockRadius; x++) {
            for (int y = -blockRadius; y < blockRadius; y++) {
                for (int z = -blockRadius; z < blockRadius; z++) {
                    BlockPos pos = BlockPos.containing(eyePos.x + x, eyePos.y + y, eyePos.z + z);

                    if (!BlockUtils.canBreak(pos)) {
                        continue;
                    }

                    if (shape == Shape.Sphere) {
                        if (closestDistanceSq(eyePos, pos) <= radius * radius) {
                            positions.add(pos);
                        }
                    } else {
                        positions.add(pos);
                    }
                }
            }
        }

        return positions;
    }

    private static Direction closestFace(Vec3 eye, BlockPos pos) {
        double dx = eye.x - (pos.getX() + 0.5);
        double dy = eye.y - (pos.getY() + 0.5);
        double dz = eye.z - (pos.getZ() + 0.5);
        double adx = Math.abs(dx);
        double ady = Math.abs(dy);
        double adz = Math.abs(dz);

        if (adx >= ady && adx >= adz) {
            return dx > 0.0 ? Direction.EAST : Direction.WEST;
        } else if (ady >= adz) {
            return dy > 0.0 ? Direction.UP : Direction.DOWN;
        } else {
            return dz > 0.0 ? Direction.SOUTH : Direction.NORTH;
        }
    }

    private static double closestDistanceSq(Vec3 eye, BlockPos pos) {
        double cx = Math.max(pos.getX(), Math.min(eye.x, pos.getX() + 1.0));
        double cy = Math.max(pos.getY(), Math.min(eye.y, pos.getY() + 1.0));
        double cz = Math.max(pos.getZ(), Math.min(eye.z, pos.getZ() + 1.0));
        double dx = eye.x - cx;
        double dy = eye.y - cy;
        double dz = eye.z - cz;
        return dx * dx + dy * dy + dz * dz;
    }

    private record EfficiencyKey(boolean toolMatch, boolean insta, float delta) {
    }
}
