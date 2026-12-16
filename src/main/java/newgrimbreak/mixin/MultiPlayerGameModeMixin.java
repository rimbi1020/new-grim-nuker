package newgrimbreak.mixin;

import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import newgrimbreak.modules.KekMine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MultiPlayerGameMode.class)
public class MultiPlayerGameModeMixin {
    @Inject(method = "startDestroyBlock", at = @At("HEAD"), cancellable = true)
    private void ngb$onStartDestroyBlock(BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> cir) {
        handle(pos, cir);
    }

    @Inject(method = "continueDestroyBlock", at = @At("HEAD"), cancellable = true)
    private void ngb$onContinueDestroyBlock(BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> cir) {
        handle(pos, cir);
    }

    private static void handle(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;

        Modules modules = Modules.get();
        if (modules == null) return;

        KekMine kekMine = modules.get(KekMine.class);
        if (kekMine != null && kekMine.isActive() && !mc.player.isCreative()) {
            if (!BlockUtils.canInstaBreak(pos) && (!kekMine.canSilentSwap() || !KekMine.bestToolInstaBreaks(pos))) {
                kekMine.onStartBreakingBlock(pos);
            } else {
                KekMine.instantKekBlock(pos);
            }
            cir.setReturnValue(true);
        }
    }
}
