package fr.kneaxy.apparition.mixin;

import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Lets a waiting player continue to the world. */
@Mixin(ServerConfigurationPacketListenerImpl.class)
public interface ConfigurationAccess {
    @Invoker("startNextTask")
    void kneaxy$next();
}