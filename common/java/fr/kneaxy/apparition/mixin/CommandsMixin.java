package fr.kneaxy.apparition.mixin;

import com.mojang.brigadier.CommandDispatcher;
import fr.kneaxy.apparition.Apparition;
import fr.kneaxy.apparition.Panel;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Adds /spawnpoints on dedicated servers. */
@Mixin(Commands.class)
public abstract class CommandsMixin {
    @Shadow @Final private CommandDispatcher<CommandSourceStack> dispatcher;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void kneaxy$register(Commands.CommandSelection selection, CommandBuildContext context, CallbackInfo ci) {
        if (Apparition.ON && selection == Commands.CommandSelection.DEDICATED) Panel.register(dispatcher);
    }
}
