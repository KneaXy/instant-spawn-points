package fr.kneaxy.apparition.mixin;

import com.mojang.authlib.GameProfile;
import fr.kneaxy.apparition.Joining;
import fr.kneaxy.apparition.Line;
import io.netty.buffer.Unpooled;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.login.ClientboundCustomQueryPacket;
import net.minecraft.network.protocol.login.ServerboundCustomQueryPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps a new player on the loading screen while no spawn point is ready.
 *
 * <p>Applied late, to see the answers after Fabric API: it remembers every question and keeps the player out until it has
 * seen the answer. It then leaves this one to the game, which would disconnect the player.
 */
@Mixin(value = ServerLoginPacketListenerImpl.class, priority = 1500)
public abstract class LoginMixin implements Joining {
    /** Large, so that it is never the number of a question of a mod loader. */
    @Unique private static final int QUESTION = 1_264_338_241;

    @Shadow @Final Connection connection;
    @Shadow GameProfile gameProfile;
    /** The game gives up after 600 of these ticks. */
    @Shadow private int tick;
    /** Written by the network thread too. */
    @Unique private volatile boolean kneaxy$asked;

    // Once the whitelist, the bans and the number of players are checked. Nothing is sent or created yet, and the game
    // calls this again on the next tick.
    @Inject(
        method = "handleAcceptedLogin",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/server/network/ServerLoginPacketListenerImpl;state:Lnet/minecraft/server/network/ServerLoginPacketListenerImpl$State;",
            opcode = 181, // PUTFIELD
            ordinal = 0),
        cancellable = true)
    private void kneaxy$wait(CallbackInfo ci) {
        if (!Line.hold((ServerLoginPacketListenerImpl) (Object) this, gameProfile.getId())) return;
        // The time in the line does not count as a slow login.
        if (tick > 0) tick--;
        ci.cancel();
    }

    /** A client without this mod answers that it does not know this question, which is enough. */
    @Override
    public void kneaxy$ask() {
        kneaxy$asked = true;
        connection.send(new ClientboundCustomQueryPacket(
            QUESTION, new ResourceLocation("kneaxyapparition", "wait"), new FriendlyByteBuf(Unpooled.buffer(0))));
    }

    @Override
    public boolean kneaxy$asked() {
        return kneaxy$asked;
    }

    @Inject(method = "handleCustomQueryPacket", at = @At("HEAD"), cancellable = true)
    private void kneaxy$answer(ServerboundCustomQueryPacket packet, CallbackInfo ci) {
        if (!kneaxy$asked || packet.getTransactionId() != QUESTION) return;
        kneaxy$asked = false;
        ci.cancel();
    }
}