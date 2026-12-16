package newgrimbreak.compat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SubRegionPlacement.RequiredEnabled;
import fi.dy.masa.litematica.selection.Box;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import fi.dy.masa.litematica.world.WorldSchematic;
import fi.dy.masa.malilib.util.position.LayerRange;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

public class LitematicaCompatImpl implements LitematicaCompat {
    private static final Minecraft mc = Minecraft.getInstance();

    @Override
    public List<BlockPos> getWrongSchematicBlocks(double range, boolean ignoreAir) {
        List<BlockPos> wrongBlocks = new ArrayList<>();

        if (mc.player == null || mc.level == null) {
            return wrongBlocks;
        }

        for (SchematicPlacement placement : DataManager.getSchematicPlacementManager().getAllSchematicsPlacements()) {
            WorldSchematic worldSchematic = SchematicWorldHandler.getSchematicWorld();

            if (placement == null || worldSchematic == null) {
                continue;
            }

            Map<String, Box> subRegions = placement.getSubRegionBoxes(RequiredEnabled.ANY);

            if (subRegions == null || subRegions.isEmpty()) {
                return wrongBlocks;
            }

            for (Box box : subRegions.values()) {
                if (box == null || box.getPos1() == null || box.getPos2() == null) {
                    continue;
                }

                BlockPos pos1 = box.getPos1();
                BlockPos pos2 = box.getPos2();
                int regionMinX = Math.min(pos1.getX(), pos2.getX());
                int regionMaxX = Math.max(pos1.getX(), pos2.getX());
                int regionMinY = Math.min(pos1.getY(), pos2.getY());
                int regionMaxY = Math.max(pos1.getY(), pos2.getY());
                int regionMinZ = Math.min(pos1.getZ(), pos2.getZ());
                int regionMaxZ = Math.max(pos1.getZ(), pos2.getZ());
                int px = mc.player.getBlockX();
                int py = mc.player.getBlockY();
                int pz = mc.player.getBlockZ();
                int minX = Math.max(regionMinX, px - 16);
                int maxX = Math.min(regionMaxX, px + 16);
                int minY = Math.max(regionMinY, py - 16);
                int maxY = Math.min(regionMaxY, py + 16);
                int minZ = Math.max(regionMinZ, pz - 16);
                int maxZ = Math.min(regionMaxZ, pz + 16);

                if (minX > maxX || minY > maxY || minZ > maxZ) {
                    continue;
                }

                for (int x = minX; x <= maxX; x++) {
                    for (int y = minY; y <= maxY; y++) {
                        for (int z = minZ; z <= maxZ; z++) {
                            BlockPos worldPos = new BlockPos(x, y, z);
                            BlockState schematicState = worldSchematic.getBlockState(worldPos);
                            BlockState currentState = mc.level.getBlockState(worldPos);

                            if (!currentState.isAir()
                                && schematicState != null
                                && (!ignoreAir || !schematicState.isAir())
                                && schematicState != currentState
                                && mc.player.distanceToSqr(worldPos.getX(), worldPos.getY(), worldPos.getZ()) <= range * range) {
                                wrongBlocks.add(worldPos);
                            }
                        }
                    }
                }
            }
        }

        return wrongBlocks;
    }

    @Override
    public List<BlockPos> getWrongBlocksInBox(BlockPos min, BlockPos max, boolean ignoreAir, int maxResults) {
        List<BlockPos> result = new ArrayList<>();

        if (mc.level == null) {
            return result;
        }

        for (SchematicPlacement placement : DataManager.getSchematicPlacementManager().getAllSchematicsPlacements()) {
            WorldSchematic worldSchematic = SchematicWorldHandler.getSchematicWorld();

            if (placement == null || worldSchematic == null) {
                continue;
            }

            Map<String, Box> subRegions = placement.getSubRegionBoxes(RequiredEnabled.ANY);

            if (subRegions == null || subRegions.isEmpty()) {
                continue;
            }

            scan:
            for (Box box : subRegions.values()) {
                if (box == null || box.getPos1() == null || box.getPos2() == null) {
                    continue;
                }

                BlockPos pos1 = box.getPos1();
                BlockPos pos2 = box.getPos2();
                int scanMinX = Math.max(Math.min(pos1.getX(), pos2.getX()), min.getX());
                int scanMaxX = Math.min(Math.max(pos1.getX(), pos2.getX()), max.getX());
                int scanMinY = Math.max(Math.min(pos1.getY(), pos2.getY()), min.getY());
                int scanMaxY = Math.min(Math.max(pos1.getY(), pos2.getY()), max.getY());
                int scanMinZ = Math.max(Math.min(pos1.getZ(), pos2.getZ()), min.getZ());
                int scanMaxZ = Math.min(Math.max(pos1.getZ(), pos2.getZ()), max.getZ());

                if (scanMinX > scanMaxX || scanMinY > scanMaxY || scanMinZ > scanMaxZ) {
                    continue;
                }

                for (int x = scanMinX; x <= scanMaxX; x++) {
                    for (int y = scanMinY; y <= scanMaxY; y++) {
                        for (int z = scanMinZ; z <= scanMaxZ; z++) {
                            if (result.size() >= maxResults) {
                                continue scan;
                            }

                            BlockPos worldPos = new BlockPos(x, y, z);
                            BlockState currentState = mc.level.getBlockState(worldPos);

                            if (currentState.isAir()) {
                                continue;
                            }

                            BlockState schematicState = worldSchematic.getBlockState(worldPos);

                            if ((!ignoreAir || schematicState != null && !schematicState.isAir()) && schematicState != currentState) {
                                result.add(worldPos);
                            }
                        }
                    }
                }
            }
        }

        return result;
    }

    @Override
    public boolean isPositionInRenderLayer(BlockPos pos) {
        LayerRange renderRange = DataManager.getRenderLayerRange();
        return renderRange == null || renderRange.isPositionWithinRange(pos);
    }

    @Override
    public PlacementBounds getPlacementBounds() {
        if (mc.player == null) {
            return null;
        }

        double px = mc.player.getX();
        double py = mc.player.getY();
        double pz = mc.player.getZ();
        PlacementBounds best = null;
        double bestDist = Double.MAX_VALUE;

        for (SchematicPlacement placement : DataManager.getSchematicPlacementManager().getAllSchematicsPlacements()) {
            if (placement == null) {
                continue;
            }

            Map<String, Box> subRegions = placement.getSubRegionBoxes(RequiredEnabled.ANY);

            if (subRegions == null) {
                continue;
            }

            int minX = Integer.MAX_VALUE;
            int minY = Integer.MAX_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int maxY = Integer.MIN_VALUE;
            int maxZ = Integer.MIN_VALUE;

            for (Box box : subRegions.values()) {
                if (box == null || box.getPos1() == null || box.getPos2() == null) {
                    continue;
                }

                minX = Math.min(minX, Math.min(box.getPos1().getX(), box.getPos2().getX()));
                minY = Math.min(minY, Math.min(box.getPos1().getY(), box.getPos2().getY()));
                minZ = Math.min(minZ, Math.min(box.getPos1().getZ(), box.getPos2().getZ()));
                maxX = Math.max(maxX, Math.max(box.getPos1().getX(), box.getPos2().getX()));
                maxY = Math.max(maxY, Math.max(box.getPos1().getY(), box.getPos2().getY()));
                maxZ = Math.max(maxZ, Math.max(box.getPos1().getZ(), box.getPos2().getZ()));
            }

            if (minX > maxX) {
                continue;
            }

            double cx = px < minX ? minX : Math.min(px, maxX + 1.0);
            double cy = py < minY ? minY : Math.min(py, maxY + 1.0);
            double cz = pz < minZ ? minZ : Math.min(pz, maxZ + 1.0);
            double dx = px - cx;
            double dy = py - cy;
            double dz = pz - cz;
            double dist = dx * dx + dy * dy + dz * dz;

            if (dist < bestDist) {
                bestDist = dist;
                best = new PlacementBounds(minX, minY, minZ, maxX, maxY, maxZ);
            }
        }

        return best;
    }
}
