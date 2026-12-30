package arch.client.worker;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.level.storage.ValueInput;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Old Structory templates contain absolute anchors from the author's world. At template placement
 * the entity position already contains the translated coordinates.
 */
@Mixin(BlockAttachedEntity.class)
abstract class FabricWorkerAnchor {
  @Shadow protected BlockPos pos;

  @Inject(method = "readAdditionalSaveData", at = @At("HEAD"), cancellable = true)
  private void archipelago$anchor(ValueInput in, CallbackInfo ci) {
    var saved = in.read("block_pos", BlockPos.CODEC).orElse(null);
    var here = ((BlockAttachedEntity) (Object) this).blockPosition();
    if (saved != null && !saved.closerThan(here, 16.0)) {
      pos = here;
      ci.cancel();
    }
  }
}
