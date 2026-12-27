package fr.kneaxy.apparition.mixin;

import fr.kneaxy.apparition.Apparition;
import net.minecraft.entity.player.ServerPlayerEntity;
import net.minecraft.world.server.ServerWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces the vanilla spawn search when a point is available.
 *
 * <p>Not injected at HEAD on purpose: BedFast cancels the method there when the player has a bed, and must always go
 * first.
 */
@Mixin(value = ServerPlayerEntity.class, remap = false)
public abstract class ServerPlayerMixin {
    @Inject(
        method = "func_205734_a",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/server/ServerWorld;func_230315_m_()Lnet/minecraft/world/DimensionType;"),
        cancellable = true)
    private void kneaxy$prepared(ServerWorld level, CallbackInfo ci) {
        if (Apparition.place((ServerPlayerEntity) (Object) this, level)) ci.cancel();
    }
}
