package fr.kneaxy.apparition.mixin;

import fr.kneaxy.apparition.Apparition;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Replaces the vanilla spawn search when a point is available.
 *
 * <p>Not injected at HEAD on purpose: FastBed cancels the method there when the player has a bed, and must always go
 * first.
 */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerMixin {
    @Inject(
        method = "fudgeSpawnLocation",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;dimensionType()Lnet/minecraft/world/level/dimension/DimensionType;"),
        cancellable = true)
    private void kneaxy$prepared(ServerLevel level, CallbackInfo ci) {
        if (Apparition.place((ServerPlayer) (Object) this, level)) ci.cancel();
    }
}
