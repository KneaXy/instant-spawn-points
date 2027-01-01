package fr.kneaxy.apparition.mixin;

import fr.kneaxy.apparition.Apparition;
import net.minecraft.network.Connection;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.Mixin;

/** Notices when a player really appears in the world. */
@Mixin(PlayerList.class)
public abstract class PlayerListMixin {
    @Inject(method = "placeNewPlayer", at = @At("TAIL"))
    private void kneaxy$joined(Connection connection, ServerPlayer player, CommonListenerCookie cookie, CallbackInfo ci) {
        Apparition.arrived(player);
    }

    @Inject(method = "respawn", at = @At("HEAD"))
    private void kneaxy$respawning(
        ServerPlayer old, boolean keepEverything, Entity.RemovalReason reason, CallbackInfoReturnable<ServerPlayer> info) {
        Apparition.respawning = true;
    }

    @Inject(method = "respawn", at = @At("RETURN"))
    private void kneaxy$respawned(
        ServerPlayer old, boolean keepEverything, Entity.RemovalReason reason, CallbackInfoReturnable<ServerPlayer> info) {
        Apparition.respawning = false;
        Apparition.arrived(info.getReturnValue());
    }
}
