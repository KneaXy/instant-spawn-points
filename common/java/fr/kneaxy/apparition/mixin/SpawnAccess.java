package fr.kneaxy.apparition.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.PlayerRespawnLogic;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Gives access to the vanilla method that finds a safe height in a column. */
@Mixin(PlayerRespawnLogic.class)
public interface SpawnAccess {
    @Invoker("getOverworldRespawnPos")
    static BlockPos kneaxy$find(ServerLevel level, int x, int z) {
        throw new AssertionError();
    }
}
