package fr.kneaxy.apparition;

import fr.kneaxy.apparition.mixin.SpawnAccess;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import net.minecraft.command.Commands;
import net.minecraft.entity.player.ServerPlayerEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.server.ServerWorld;
import net.minecraft.world.server.TicketType;
import net.minecraft.world.storage.FolderName;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ExtensionPoint;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.server.FMLServerStartedEvent;
import net.minecraftforge.fml.event.server.FMLServerStoppingEvent;
import net.minecraftforge.fml.network.FMLNetworkConstants;
import org.apache.commons.lang3.tuple.Pair;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Keeps a few random spawn points ready, with the terrain around them already generated.
 *
 * <p>Everything here runs on the server thread. Chunk generation itself is still done by Minecraft's worker threads.
 *
 * <p>Names such as func_73046_m are SRG names, the ones Minecraft 1.16.5 uses when running with Forge.
 */
@Mod("kneaxyapparition")
public final class Apparition {
    static final Logger LOG = LogManager.getLogger("Instant Spawn Points");

    static final boolean ON = Boolean.parseBoolean(System.getProperty("kneaxyapparition.actif", "true"));
    /** Ticks before an extra point is released, so points are not lost when a player leaves for a moment. */
    static final int KEEP_EXTRA = 6000;

    /** One key per spot, so releasing a spot never unloads chunks shared with another one. */
    static final TicketType<Spot> TICKET =
        TicketType.func_219484_a("kneaxy_apparition", Comparator.comparingInt(spot -> spot.id));
    static int ids;

    /** A spawn point, ready or being prepared. */
    static final class Spot {
        final int id = ids++;
        /** Center chunk. */
        final ChunkPos c;
        /** Chunks not requested yet, closest first. */
        final List<ChunkPos> todo = new ArrayList<>();
        /** Chunks requested but not loaded yet. */
        final List<ChunkPos> wait = new ArrayList<>();
        /** Chunks kept loaded by this spot. */
        final List<ChunkPos> held = new ArrayList<>();
        /** Exact position, or null while the center chunk is being checked. */
        BlockPos pos;
        boolean ready;
        final long t = System.nanoTime();

        Spot(ChunkPos center) {
            this.c = center;
            int radius = Settings.radius();
            for (int x = -radius; x <= radius; x++) {
                for (int z = -radius; z <= radius; z++) {
                    todo.add(new ChunkPos(center.field_77276_a + x, center.field_77275_b + z));
                }
            }
            todo.sort(Comparator.comparingInt(chunk -> Math.max(
                Math.abs(chunk.field_77276_a - center.field_77276_a),
                Math.abs(chunk.field_77275_b - center.field_77275_b))));
        }
    }

    /** A used spot. Its chunks stay loaded for 600 ticks, the time for the player to settle in. */
    static final class Old {
        final Spot s;
        int ticks = 600;

        Old(Spot spot) {
            this.s = spot;
        }
    }

    static ServerWorld world;
    static final List<Spot> spots = new ArrayList<>();
    static final List<Old> old = new ArrayList<>();
    /** Center chunks of points generated earlier but not kept loaded now. They are used first when points are needed. */
    static final List<ChunkPos> parked = new ArrayList<>();
    /** Ticks since there are more points than needed. */
    static int extra;
    static int checks;
    static final Random RND = new Random();
    static int fails;
    /** Ticks to wait before trying again. */
    static int pause;

    public Apparition() {
        // Players can join without the mod.
        ModLoadingContext.get().registerExtensionPoint(
            ExtensionPoint.DISPLAYTEST,
            () -> Pair.of(() -> FMLNetworkConstants.IGNORESERVERONLY, (remote, isServer) -> true));
        MinecraftForge.EVENT_BUS.register(this);
    }

    static Path file(MinecraftServer server) {
        return server.func_240776_a_(FolderName.field_237253_i_).resolve("data").resolve("kneaxy_apparition.txt");
    }

    /** Number of points kept ready for the players online now. */
    static int wanted() {
        return Settings.points(world.func_73046_m().func_71233_x(), Settings.threads());
    }

    static int readyCount() {
        int count = 0;
        for (Spot spot : spots) if (spot.ready) count++;
        return count;
    }

    /** Saves the center chunk of each valid spot, so they can be reused after a restart. */
    static void save() {
        if (world == null) return;
        List<String> lines = new ArrayList<>();
        for (Spot spot : spots) {
            if (spot.pos != null) lines.add(spot.c.field_77276_a + " " + spot.c.field_77275_b);
        }
        for (ChunkPos chunk : parked) lines.add(chunk.field_77276_a + " " + chunk.field_77275_b);
        try {
            // Write to a temporary file first, so a crash cannot leave a half-written list.
            Path file = file(world.func_73046_m());
            Files.createDirectories(file.getParent());
            Path temporary = file.resolveSibling("kneaxy_apparition.tmp");
            Files.write(temporary, lines);
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException error) {
            LOG.error("[Instant Spawn Points] Could not save spawn points", error);
        }
    }

    @SubscribeEvent
    public void commands(RegisterCommandsEvent event) {
        if (ON && event.getEnvironment() == Commands.EnvironmentType.DEDICATED) Panel.register(event.getDispatcher());
    }

    @SubscribeEvent
    public void started(FMLServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        spots.clear();
        old.clear();
        parked.clear();
        fails = pause = extra = 0;
        world = null;
        if (!server.func_71262_S()) return; // dedicated servers only
        world = server.func_71218_a(World.field_234918_g_);
        Settings.start();
        if (ON && world != null && Files.exists(file(server))) {
            try {
                for (String line : Files.readAllLines(file(server))) {
                    String[] parts = line.trim().split(" ");
                    if (parts.length == 2) {
                        parked.add(new ChunkPos(Integer.parseInt(parts[0]), Integer.parseInt(parts[1])));
                    }
                }
            } catch (IOException | NumberFormatException error) {
                LOG.error("[Instant Spawn Points] Could not read spawn points", error);
            }
        }
        LOG.info(
            "[Instant Spawn Points] Ready: enabled={} points={} threads={} radius={} restored={}",
            ON, world == null ? 0 : wanted(), Settings.threads(), Settings.radius(), parked.size());
    }

    @SubscribeEvent
    public void stopping(FMLServerStoppingEvent event) {
        save();
        world = null;
        spots.clear();
        old.clear();
        parked.clear();
    }

    /** Stops keeping one spot loaded, but remembers where it is. */
    static void park() {
        Spot spot = spots.get(spots.size() - 1);
        for (Spot candidate : spots) {
            if (!candidate.ready) spot = candidate;
        }
        release(spot);
        spots.remove(spot);
        if (spot.pos != null) parked.add(spot.c);
        save();
        LOG.info("[Instant Spawn Points] Fewer points needed, keeping {}", spots.size());
    }

    /** The vanilla random search is only used in worlds with a sky, and not in Adventure mode. */
    static boolean normal(ServerWorld level) {
        return level.func_230315_m_().func_218272_d()
            && level.func_73046_m().func_240793_aU_().func_76077_q() != GameType.ADVENTURE;
    }

    /** Picks a random chunk inside the spawn radius and the world border, avoiding oceans and rivers. */
    static ChunkPos pick() {
        BlockPos origin = world.func_241135_u_();
        int radius = Math.max(0, world.func_73046_m().func_184108_a(world));
        for (int i = 0; i < 64; i++) {
            int x = origin.func_177958_n() + RND.nextInt(2 * radius + 1) - radius;
            int z = origin.func_177952_p() + RND.nextInt(2 * radius + 1) - radius;
            if (!world.func_175723_af().func_177746_a(new BlockPos(x, 64, z))) continue;
            // Asks the biome provider directly, so no chunk is generated here.
            Biome.Category category = world.func_72863_F().func_201711_g().func_202090_b()
                .func_225526_b_(((x >> 4) << 2) + 2, 16, ((z >> 4) << 2) + 2).func_201856_r();
            if (category != Biome.Category.OCEAN && category != Biome.Category.RIVER) {
                return new ChunkPos(x >> 4, z >> 4);
            }
        }
        return null;
    }

    /** True if a player fits here: nothing in the way, no fluid, and a solid block below. */
    static boolean free(ServerWorld level, BlockPos pos) {
        double x = pos.func_177958_n() + .5;
        double y = pos.func_177956_o();
        double z = pos.func_177952_p() + .5;
        return level.func_226664_a_(new AxisAlignedBB(x - .3, y, z - .3, x + .3, y + 1.8, z + .3))
            && level.func_204610_c(pos).func_206888_e()
            && level.func_180495_p(pos.func_177977_b()).func_185904_a().func_76230_c();
    }

    /** Looks for a safe position in a chunk, starting from its center. */
    static BlockPos find(ServerWorld level, ChunkPos chunk) {
        List<int[]> columns = new ArrayList<>();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                columns.add(new int[] {x, z});
            }
        }
        columns.sort(Comparator.comparingInt(column -> Math.abs(column[0] - 8) + Math.abs(column[1] - 8)));
        for (int[] column : columns) {
            BlockPos pos = SpawnAccess.kneaxy$find(
                level, chunk.func_180334_c() + column[0], chunk.func_180333_d() + column[1], false);
            if (pos != null && pos.func_177956_o() >= 62 && free(level, pos)) return pos.func_185334_h();
        }
        return null;
    }

    static void hold(ChunkPos chunk, Spot spot) {
        world.func_72863_F().func_217228_a(TICKET, chunk, 0, spot);
        spot.held.add(chunk);
        spot.wait.add(chunk);
    }

    static void release(Spot spot) {
        if (world != null) {
            for (ChunkPos chunk : spot.held) world.func_72863_F().func_217222_b(TICKET, chunk, 0, spot);
        }
        spot.held.clear();
    }

    static boolean loaded(ChunkPos chunk) {
        return world.func_72863_F().func_225313_a(chunk.field_77276_a, chunk.field_77275_b) != null;
    }

    /**
     * Prepares the spots little by little. Called on every server loop, even when another mod pauses the empty server
     * and tick events stop.
     */
    public static void tick(MinecraftServer server) {
        if (!ON || world == null || world.func_73046_m() != server || !normal(world)) return;

        for (Iterator<Old> iterator = old.iterator(); iterator.hasNext();) {
            Old used = iterator.next();
            if (--used.ticks <= 0) {
                release(used.s);
                iterator.remove();
            }
        }
        if (++checks % 100 == 0) Settings.reload();
        int wanted = wanted();
        if (spots.size() <= wanted) {
            extra = 0;
        } else if (++extra >= KEEP_EXTRA) {
            extra = 0;
            while (spots.size() > wanted) park();
        }
        if (pause > 0) {
            pause--;
            return;
        }

        // Continue the first unfinished spot, or start a new one.
        Spot spot = null;
        for (Spot candidate : spots) {
            if (!candidate.ready && readyCount() < wanted) {
                spot = candidate;
                break;
            }
        }
        if (spot == null) {
            if (spots.size() >= wanted) return;
            ChunkPos center = parked.isEmpty() ? pick() : parked.remove(0);
            if (center == null) {
                pause = 1200;
                return;
            }
            // Keep spots apart, but less so when the spawn radius is small.
            int gap = Math.min(2 * Settings.radius() + 1, Math.max(1, world.func_73046_m().func_184108_a(world) / 32));
            for (Spot other : spots) {
                if (Math.max(
                        Math.abs(other.c.field_77276_a - center.field_77276_a),
                        Math.abs(other.c.field_77275_b - center.field_77275_b)) < gap) {
                    pause = 20;
                    return;
                }
            }
            spots.add(spot = new Spot(center));
        }

        spot.wait.removeIf(Apparition::loaded);
        if (spot.pos == null) {
            // Check the center chunk alone first: if it is not suitable, almost nothing was generated.
            if (spot.held.isEmpty()) {
                hold(spot.todo.remove(0), spot);
                return;
            }
            if (!spot.wait.isEmpty()) return;
            spot.pos = find(world, spot.c);
            if (spot.pos == null) {
                release(spot);
                spots.remove(spot);
                if (++fails >= 60) {
                    fails = 0;
                    pause = 6000;
                    LOG.warn("[Instant Spawn Points] No valid spot after 60 tries, pausing for 5 minutes");
                }
                return;
            }
            fails = 0;
            save();
        }

        // Go faster when nobody is online.
        int max = world.func_73046_m().func_71233_x() == 0 ? 16 : 3;
        while (spot.wait.size() < max && !spot.todo.isEmpty()) hold(spot.todo.remove(0), spot);
        if (spot.todo.isEmpty() && spot.wait.isEmpty()) {
            spot.ready = true;
            LOG.info(
                "[Instant Spawn Points] Spawn point ready at {} {} {} ({} chunks, {} s)",
                spot.pos.func_177958_n(), spot.pos.func_177956_o(), spot.pos.func_177952_p(),
                spot.held.size(), (System.nanoTime() - spot.t) / 1000000000L);
        }
    }

    /**
     * Places a player on a prepared point. The point is not used up here, because a returning player is moved back to
     * their saved position afterwards.
     *
     * @return true if the vanilla search can be skipped
     */
    public static boolean place(ServerPlayerEntity player, ServerWorld level) {
        if (!ON || world == null || level != world || !level.func_73046_m().func_213162_bc() || !normal(level)) {
            return false;
        }
        if (player instanceof FakePlayer) {
            player.func_174828_a(level.func_241135_u_(), 0, 0);
            return true;
        }
        // First pass: finished points only. Second pass: any point with a known position.
        for (int pass = 0; pass < 2; pass++) {
            for (Spot spot : new ArrayList<>(spots)) {
                if (spot.pos == null || (pass == 0 && !spot.ready) || !loaded(spot.c)) continue;
                if (!free(level, spot.pos)) {
                    BlockPos other = find(level, spot.c);
                    if (other == null) {
                        old.add(new Old(spot));
                        spots.remove(spot);
                        continue;
                    }
                    spot.pos = other;
                }
                player.func_174828_a(spot.pos, 0, 0);
                return true;
            }
        }
        LOG.info("[Instant Spawn Points] No point ready, using the vanilla search");
        return false;
    }

    /** Marks a point as used when a player really appears on it. */
    static void arrived(ServerPlayerEntity player) {
        if (world == null || player.field_70170_p != world) return;
        for (Spot spot : spots) {
            if (spot.pos != null
                && Math.abs(player.func_226277_ct_() - spot.pos.func_177958_n() - .5) < 2
                && Math.abs(player.func_226281_cx_() - spot.pos.func_177952_p() - .5) < 2
                && Math.abs(player.func_226278_cu_() - spot.pos.func_177956_o()) < 4) {
                spots.remove(spot);
                old.add(new Old(spot));
                save();
                LOG.info("[Instant Spawn Points] Spawn point used, preparing the next one");
                return;
            }
        }
    }

    @SubscribeEvent
    public void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getPlayer() instanceof ServerPlayerEntity) arrived((ServerPlayerEntity) event.getPlayer());
    }

    @SubscribeEvent
    public void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!event.isEndConquered() && event.getPlayer() instanceof ServerPlayerEntity) {
            arrived((ServerPlayerEntity) event.getPlayer());
        }
    }
}
