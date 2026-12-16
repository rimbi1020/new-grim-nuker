package newgrimbreak.compat;

import java.util.List;

import net.minecraft.core.BlockPos;

public interface LitematicaCompat {
    List<BlockPos> getWrongSchematicBlocks(double range, boolean ignoreAir);

    List<BlockPos> getWrongBlocksInBox(BlockPos min, BlockPos max, boolean ignoreAir, int maxResults);

    boolean isPositionInRenderLayer(BlockPos pos);

    PlacementBounds getPlacementBounds();

    record PlacementBounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
    }

    static boolean isLoaded() {
        return Holder.INSTANCE != null;
    }

    static LitematicaCompat get() {
        return Holder.INSTANCE;
    }

    static void setInstance(LitematicaCompat instance) {
        Holder.INSTANCE = instance;
    }

    final class Holder {
        private static LitematicaCompat INSTANCE;

        private Holder() {
        }
    }
}
