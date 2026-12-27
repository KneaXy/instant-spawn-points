package fr.kneaxy.apparition.mixin;

import net.minecraft.entity.player.SpawnLocationHelper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.server.ServerWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Gives access to the vanilla method that finds a safe height in a column. */
@Mixin(value = SpawnLocationHelper.class, remap = false)
public interface SpawnAccess {
    @Invoker(value = "func_241092_a_", remap = false)
    static BlockPos kneaxy$find(ServerWorld level, int x, int z, boolean checkSpawnBlock) {
        throw new AssertionError();
    }
}
