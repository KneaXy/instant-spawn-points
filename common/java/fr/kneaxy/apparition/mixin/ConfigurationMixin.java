package fr.kneaxy.apparition.mixin;

import fr.kneaxy.apparition.Line;
import java.util.Queue;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.minecraft.server.network.config.JoinWorldTask;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps a new player on the loading screen while no spawn point is ready. The connection is kept alive by the game. */
@Mixin(ServerConfigurationPacketListenerImpl.class)
public abstract class ConfigurationMixin {
    @Shadow @Final private Queue<ConfigurationTask> configurationTasks;
    @Shadow private ConfigurationTask currentTask;

    @Inject(method = "startNextTask", at = @At("HEAD"), cancellable = true)
    private void kneaxy$wait(CallbackInfo ci) {
        if (currentTask == null && configurationTasks.peek() instanceof JoinWorldTask
            && Line.hold((ServerConfigurationPacketListenerImpl) (Object) this)) ci.cancel();
    }
}