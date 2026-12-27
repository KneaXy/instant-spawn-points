package fr.kneaxy.apparition.mixin;

import fr.kneaxy.apparition.Apparition;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Calls the mod on every server loop. */
@Mixin(value = MinecraftServer.class, remap = false)
public abstract class ServerLoopMixin {
    @Inject(method = "func_213202_o", at = @At("HEAD"))
    private void kneaxy$prepare(CallbackInfo ci) {
        Apparition.tick((MinecraftServer) (Object) this);
    }
}
