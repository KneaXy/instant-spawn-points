package fr.kneaxy.apparition.mixin;

import fr.kneaxy.apparition.Apparition;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.Mixin;

/** Calls the mod on every server loop, and when the server stops. */
@Mixin(MinecraftServer.class)
public abstract class ServerLoopMixin {
    @Inject(method = "waitUntilNextTick", at = @At("HEAD"))
    private void kneaxy$prepare(CallbackInfo ci) {
        Apparition.tick((MinecraftServer) (Object) this);
    }

    @Inject(method = "stopServer", at = @At("HEAD"))
    private void kneaxy$stop(CallbackInfo ci) {
        Apparition.stop((MinecraftServer) (Object) this);
    }
}
