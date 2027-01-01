package fr.kneaxy.apparition.mixin;

import fr.kneaxy.apparition.Line;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps a dead player on the death screen while no spawn point is ready. */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class GameMixin {
    // Once the game is on the server thread.
    @Inject(
        method = "handleClientCommand",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;resetLastActionTime()V"),
        cancellable = true)
    private void kneaxy$wait(ServerboundClientCommandPacket packet, CallbackInfo ci) {
        if (Line.hold((ServerGamePacketListenerImpl) (Object) this, packet)) ci.cancel();
    }
}
