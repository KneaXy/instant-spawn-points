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
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Keeps a few random spawn points ready, with the terrain around them already generated.
 *
 * <p>Everything here runs on the server thread. Chunk generation itself is still done by Minecraft's worker threads.
 */
public final class Apparition {
    static final Logger LOG = LogManager.getLogger("Instant Spawn Points");

    public static final boolean ON = Boolean.parseBoolean(System.getProperty("kneaxyapparition.actif", "true"));
    /** Ticks before an extra point is released, so points are not lost when a player leaves for a moment. */
    static final int KEEP_EXTRA = 6000;

    /** One key per spot, so releasing a spot never unloads chunks shared with another one. */
    static final TicketType<Spot> TICKET =
        TicketType.create("kneaxy_apparition", Comparator.comparingInt(spot -> spot.id));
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
                    todo.add(new ChunkPos(center.x + x, center.z + z));
                }
            }
            todo.sort(Comparator.comparingInt(chunk -> Math.max(
                Math.abs(chunk.x - center.x),
                Math.abs(chunk.z - center.z))));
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

    static ServerLevel world;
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

    /** The server already started here, to notice when another one starts. */
    private static MinecraftServer known;

    private Apparition() {}

    static Path file(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("kneaxy_apparition.txt");
    }

    /** Number of points kept ready for the players online now. */
    static int wanted() {
        return Settings.points(world.getServer().getPlayerCount(), Settings.threads());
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
            if (spot.pos != null) lines.add(spot.c.x + " " + spot.c.z);
        }
        for (ChunkPos chunk : parked) lines.add(chunk.x + " " + chunk.z);
        try {
            // Write to a temporary file first, so a crash cannot leave a half-written list.
            Path file = file(world.getServer());
            Files.createDirectories(file.getParent());
            Path temporary = file.resolveSibling("kneaxy_apparition.tmp");
            Files.write(temporary, lines);
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException error) {
                // Not supported here, or another program is reading the file.
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException error) {
            LOG.error("[Instant Spawn Points] Could not save spawn points", error);
        }
    }

    private static void start(MinecraftServer server) {
        known = server;
        spots.clear();
        old.clear();
        parked.clear();
        fails = pause = extra = 0;
        world = null;
        if (!server.isDedicatedServer()) return; // dedicated servers only
        world = server.getLevel(ServerLevel.OVERWORLD);
        Settings.start(server.getServerDirectory().toPath().resolve("config"));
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

    public static void stop(MinecraftServer server) {
        if (known != server) return;
        save();
        known = null;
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
    static boolean normal(ServerLevel level) {
        return level.dimensionType().hasSkyLight()
            && level.getServer().getWorldData().getGameType() != GameType.ADVENTURE;
    }

    /** Picks a random chunk inside the spawn radius and the world border, avoiding oceans and rivers. */
    static ChunkPos pick() {
        BlockPos origin = world.getSharedSpawnPos();
        int radius = Math.max(0, world.getServer().getSpawnRadius(world));
        for (int i = 0; i < 64; i++) {
            int x = origin.getX() + RND.nextInt(2 * radius + 1) - radius;
            int z = origin.getZ() + RND.nextInt(2 * radius + 1) - radius;
            if (!world.getWorldBorder().isWithinBounds(new BlockPos(x, 64, z))) continue;
            // Asks the biome provider directly, so no chunk is generated here.
            Holder<Biome> biome = world.getChunkSource().getGenerator().getBiomeSource().getNoiseBiome(
                ((x >> 4) << 2) + 2, 16, ((z >> 4) << 2) + 2, world.getChunkSource().randomState().sampler());
            if (!biome.is(BiomeTags.IS_OCEAN) && !biome.is(BiomeTags.IS_RIVER)) {
                return new ChunkPos(x >> 4, z >> 4);
            }
        }
        return null;
    }

    /** True if a player fits here: nothing in the way, no fluid, and a solid block below. */
    static boolean free(ServerLevel level, BlockPos pos) {
        double x = pos.getX() + .5;
        double y = pos.getY();
        double z = pos.getZ() + .5;
        return level.noCollision(new AABB(x - .3, y, z - .3, x + .3, y + 1.8, z + .3))
            && level.getFluidState(pos).isEmpty()
            && level.getBlockState(pos.below()).blocksMotion();
    }

    /** Looks for a safe position in a chunk, starting from its center. */
    static BlockPos find(ServerLevel level, ChunkPos chunk) {
        List<int[]> columns = new ArrayList<>();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                columns.add(new int[] {x, z});
            }
        }
        columns.sort(Comparator.comparingInt(column -> Math.abs(column[0] - 8) + Math.abs(column[1] - 8)));
        for (int[] column : columns) {
            BlockPos pos = SpawnAccess.kneaxy$find(
                level, chunk.getMinBlockX() + column[0], chunk.getMinBlockZ() + column[1]);
            if (pos != null && pos.getY() >= level.getSeaLevel() - 1 && free(level, pos)) return pos.immutable();
        }
        return null;
    }

    static void hold(ChunkPos chunk, Spot spot) {
        world.getChunkSource().addRegionTicket(TICKET, chunk, 0, spot);
        spot.held.add(chunk);
        spot.wait.add(chunk);
    }

    static void release(Spot spot) {
        if (world != null) {
            for (ChunkPos chunk : spot.held) world.getChunkSource().removeRegionTicket(TICKET, chunk, 0, spot);
        }
        spot.held.clear();
    }

    static boolean loaded(ChunkPos chunk) {
        return world.getChunkSource().getChunkNow(chunk.x, chunk.z) != null;
    }

    /**
     * Prepares the spots little by little. Called on every server loop, even when another mod pauses the empty server
     * and tick events stop.
     */
    public static void tick(MinecraftServer server) {
        // Also called while the world is being prepared: wait until the server is ready.
        if (!ON || !server.isReady()) return;
        if (known != server) start(server);
        if (world == null || !normal(world)) return;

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
            int gap = Math.min(2 * Settings.radius() + 1, Math.max(1, world.getServer().getSpawnRadius(world) / 32));
            for (Spot other : spots) {
                if (Math.max(
                        Math.abs(other.c.x - center.x),
                        Math.abs(other.c.z - center.z)) < gap) {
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
        int max = world.getServer().getPlayerCount() == 0 ? 16 : 3;
        while (spot.wait.size() < max && !spot.todo.isEmpty()) hold(spot.todo.remove(0), spot);
        if (spot.todo.isEmpty() && spot.wait.isEmpty()) {
            spot.ready = true;
            LOG.info(
                "[Instant Spawn Points] Spawn point ready at {} {} {} ({} chunks, {} s)",
                spot.pos.getX(), spot.pos.getY(), spot.pos.getZ(),
                spot.held.size(), (System.nanoTime() - spot.t) / 1000000000L);
        }
    }

    /**
     * Places a player on a prepared point. The point is not used up here, because a returning player is moved back to
     * their saved position afterwards.
     *
     * @return true if the vanilla search can be skipped
     */
    public static boolean place(ServerPlayer player, ServerLevel level) {
        if (!ON || world == null || level != world || !level.getServer().isReady() || !normal(level)) {
            return false;
        }
        // Fake players made by other mods are not real new players: do not use a point for them.
        if (player.getClass() != ServerPlayer.class) {
            player.moveTo(level.getSharedSpawnPos(), 0, 0);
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
                player.moveTo(spot.pos, 0, 0);
                return true;
            }
        }
        LOG.info("[Instant Spawn Points] No point ready, using the vanilla search");
        return false;
    }

    /** Marks a point as used when a player really appears on it. */
    public static void arrived(ServerPlayer player) {
        if (world == null || player.serverLevel() != world) return;
        for (Spot spot : spots) {
            if (spot.pos != null
                && Math.abs(player.getX() - spot.pos.getX() - .5) < 2
                && Math.abs(player.getZ() - spot.pos.getZ() - .5) < 2
                && Math.abs(player.getY() - spot.pos.getY()) < 4) {
                spots.remove(spot);
                old.add(new Old(spot));
                save();
                LOG.info("[Instant Spawn Points] Spawn point used, preparing the next one");
                return;
            }
        }
    }
}
