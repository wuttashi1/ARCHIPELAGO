package arch.client;

import static arch.Relief.*;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

final class SurveySample {
  static void capture(ChunkAccess c, int x, int z, int n, byte[] raw) {
    var pos = new BlockPos.MutableBlockPos();
    int x0 = c.getPos().getMinBlockX(), z0 = c.getPos().getMinBlockZ();
    for (int pz = Math.max(z0, z); pz < Math.min(z0 + 16, z + n); pz++)
      for (int px = Math.max(x0, x); px < Math.min(x0 + 16, x + n); px++) {
        int y = c.getHeight(Heightmap.Types.OCEAN_FLOOR, px & 15, pz & 15);
        int mat = GRASS, tree = 0;
        for (; y > 31; y--) {
          var b = c.getBlockState(pos.set(px, y, pz));
          if (b.is(BlockTags.LOGS)) {
            tree =
                b.is(Blocks.SPRUCE_LOG)
                    ? SPRUCE
                    : b.is(Blocks.BIRCH_LOG)
                        ? BIRCH
                        : b.is(Blocks.JUNGLE_LOG)
                            ? JUNGLE
                            : b.is(Blocks.ACACIA_LOG)
                                ? ACACIA
                                : b.is(Blocks.CHERRY_LOG) ? CHERRY : OAK;
            continue;
          }
          if (b.is(BlockTags.LEAVES) || b.isAir() || !b.getFluidState().isEmpty()) continue;
          if (b.is(Blocks.SAND) || b.is(Blocks.SANDSTONE)) mat = SAND;
          else if (b.is(Blocks.STONE)
              || b.is(Blocks.ANDESITE)
              || b.is(Blocks.GRANITE)
              || b.is(Blocks.DIORITE)) mat = STONE;
          else if (b.is(Blocks.GRAVEL)) mat = GRAVEL;
          else if (b.is(Blocks.RED_SAND) || b.is(Blocks.TERRACOTTA)) mat = RED;
          else if (b.is(Blocks.SNOW_BLOCK) || b.is(Blocks.SNOW) || b.is(Blocks.POWDER_SNOW))
            mat = SNOW;
          else if (b.is(Blocks.DIRT) || b.is(Blocks.PODZOL) || b.is(Blocks.COARSE_DIRT)) mat = DIRT;
          else if (!b.is(Blocks.GRASS_BLOCK) && !b.is(Blocks.MYCELIUM) && !b.is(Blocks.MOSS_BLOCK))
            continue;
          break;
        }
        int i = ((pz - z) * n + px - x) * 2;
        String id =
            c.getNoiseBiome(px >> 2, y >> 2, pz >> 2)
                .unwrapKey()
                .orElseThrow()
                .identifier()
                .getPath();
        raw[i] = (byte) (Math.clamp(y, 31, 263) - 31);
        raw[i + 1] = (byte) (tree != 0 && y >= 65 ? tree : mat);
        // One surface sample per Minecraft biome cell. A single writer even across chunk seams.
        if (((pz - z) & 3) == 0 && ((px - x) & 3) == 0)
          raw[2 * n * n + biomeIndex(n, i / 2)] = (byte) biome(id);
      }
  }
}
