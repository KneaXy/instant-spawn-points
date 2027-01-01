package fr.kneaxy.apparition;

import fr.kneaxy.apparition.mixin.SpawnAccess;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.entity.EntityType;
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

    /** Ticks without a single new chunk before a point is given up: 10 minutes, to be patient with slow modpacks. */
    static final int STUCK = 12000;
    /** Chunks a spot needs before a waiting player can use it: 9 = 3 x 3. */
    static final int NEAR = 9;
    /** One key per spot, so releasing a spot never unloads chunks shared with another one. */
    static final TicketType<Spot> TICKET =
        TicketType.create("kneaxy_apparition", Comparator.comparingInt(spot -> spot.id));
    static int ids;

    /** A spawn point, ready or being prepared. */
    static final class Spot {
        final int id = ids++;
        /** Center chunk. */
        final ChunkPos c;
        /** Column to try first, inside the center chunk. */
        final int x;
        final int z;
        /** Chunks not requested yet, closest first. */
        final List<ChunkPos> todo = new ArrayList<>();
        /** Chunks requested but not loaded yet. */
        final List<ChunkPos> wait = new ArrayList<>();
        /** Chunks kept loaded by this spot. */
        final List<ChunkPos> held = new ArrayList<>();
        /** Exact position, or null while the center chunk is being checked. */
        BlockPos pos;
        boolean ready;
        /** Comes from the saved points and is not checked again yet. Until then it must stay in the saved list. */
        boolean saved;
        /** Ticks since the last chunk was loaded. */
        int idle;
        /** The player this spot is kept for, between the end of the wait and the moment this player appears. */
        UUID owner;
        /** Its center passes before the terrain of the players, because somebody is waiting for it. */
        boolean first;
        long until;
        final long t = System.nanoTime();

        boolean reserved() {
            return owner != null && System.nanoTime() - until < 0;
        }

        Spot(BlockPos column) {
            ChunkPos center = new ChunkPos(column);
            this.c = center;
            this.x = column.getX();
            this.z = column.getZ();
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
    /** The saved points exist but could not be read, for example because another program is using the file. */
    static boolean unread;
    /** The last save failed, so it must be done again. */
    static boolean unsaved;
    /** Points used during that time. They must not come back when the file can be read again. */
    static final Set<ChunkPos> used = new HashSet<>();
    /** Ticks since there are more points than needed. */
    static int extra;
    static int checks;
    static final Random RND = new Random();
    static int fails;
    /** Series of failed tries in a row, to wait longer each time. */
    static int series;
    /** World spawn and spawn radius at the last check. */
    static BlockPos knownSpawn;
    static int knownRadius;
    /** Ticks to wait before trying again. */
    static int pause;
    /** No valid place was found for a while: nobody has to wait for one. */
    static boolean noPlace;
    /** A player is being created for a respawn. The game moves this player right after. */
    public static boolean respawning;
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

    /** Reads the saved points. Until this works, the file is left unchanged, so the points in it cannot be lost. */
    static void read() {
        try {
            // With this charset, a damaged line is skipped and the others are still read.
            for (String line : Files.readAllLines(file(world.getServer()), StandardCharsets.ISO_8859_1)) {
                String[] parts = line.trim().split(" ");
                if (line.trim().matches("-?\\d{1,8} -?\\d{1,8}")) {
                    ChunkPos chunk = new ChunkPos(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
                    if (used.contains(chunk)) continue; // a new spot there is saved only after its own check
                    boolean known = parked.contains(chunk);
                    for (Spot spot : spots) {
                        if (!spot.c.equals(chunk)) continue;
                        known = true;
                        spot.saved = true;
                    }
                    if (!known) parked.add(chunk);
                }
            }
            if (unread) LOG.info("[Instant Spawn Points] The saved spawn points can be read again");
            unread = false;
            used.clear();
        } catch (NoSuchFileException error) {
            unread = false; // nothing saved yet
        } catch (IOException error) {
            if (!unread) LOG.error("[Instant Spawn Points] Could not read spawn points, trying again later", error);
            unread = true;
        }
    }

    /** Saves the center chunk of each valid or restored spot, so they can be reused after a restart. */
    static void save() {
        if (world == null) return;
        if (unread) read();
        if (unread) return;
        List<String> lines = new ArrayList<>();
        for (Spot spot : spots) {
            if (spot.pos != null || spot.saved) lines.add(spot.c.x + " " + spot.c.z);
        }
        for (ChunkPos chunk : parked) lines.add(chunk.x + " " + chunk.z);
        try {
            // Write to a temporary file first, so a crash cannot leave a half-written list.
            Path file = file(world.getServer());
            Files.createDirectories(file.getParent());
            Path temporary = file.resolveSibling("kneaxy_apparition.tmp");
            Files.write(temporary, lines);
            replace(temporary, file);
            unsaved = false;
        } catch (IOException error) {
            if (!unsaved) LOG.error("[Instant Spawn Points] Could not save spawn points, trying again later", error);
            unsaved = true;
        }
    }

    /**
     * Replaces a file in one step. If another program is using it, this fails and the old file is left as it was: a
     * replacement in two steps could erase the old file first, then fail.
     */
    static void replace(Path temporary, Path file) throws IOException {
        try {
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException error) {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void start(MinecraftServer server) {
        known = server;
        spots.clear();
        old.clear();
        parked.clear();
        fails = series = pause = extra = 0;
        noPlace = respawning = false;
        Line.clear();
        world = null;
        if (!server.isDedicatedServer()) return; // dedicated servers only
        world = server.getLevel(ServerLevel.OVERWORLD);
        Settings.start(server.getServerDirectory().resolve("config"));
        unread = unsaved = false;
        used.clear();
        if (ON && world != null) read();
        LOG.info(
            "[Instant Spawn Points] Ready: enabled={} points={} threads={} radius={} restored={}",
            ON, world == null ? 0 : wanted(), Settings.threads(), Settings.radius(), parked.size());
    }

    public static void stop(MinecraftServer server) {
        if (known != server) return;
        save();
        known = null;
        Line.clear();
        world = null;
        spots.clear();
        old.clear();
        parked.clear();
    }

    /** Stops keeping one spot loaded, but remembers where it is. False if all of them are kept for somebody. */
    static boolean park() {
        Spot spot = null;
        for (Spot candidate : spots) {
            if (!candidate.reserved() && (spot == null || spot.ready || !candidate.ready)) spot = candidate;
        }
        if (spot == null) return false;
        release(spot);
        spots.remove(spot);
        if (spot.pos != null || spot.saved) parked.add(spot.c);
        save();
        LOG.info("[Instant Spawn Points] Fewer points needed, keeping {}", spots.size());
        return true;
    }

    /** The vanilla random search is only used in worlds with a sky, and not in Adventure mode. */
    static boolean normal(ServerLevel level) {
        return level.dimensionType().hasSkyLight()
            && level.getServer().getWorldData().getGameType() != GameType.ADVENTURE;
    }

    /** The spawn radius, limited by the world border like in the vanilla search. */
    static int spawnRadius() {
        BlockPos origin = world.getSharedSpawnPos();
        double border = world.getWorldBorder().getDistanceToBorder(origin.getX(), origin.getZ());
        return (int) Math.max(0, Math.min(world.getServer().getSpawnRadius(world), Math.floor(border)));
    }

    /** True if a player can appear in this column with the current world spawn, spawn radius and world border. */
    static boolean allowed(int x, int z) {
        BlockPos origin = world.getSharedSpawnPos();
        int radius = spawnRadius();
        // One block of margin, so the player never touches the border.
        return Math.abs(x - origin.getX()) <= radius && Math.abs(z - origin.getZ()) <= radius
            && world.getWorldBorder().isWithinBounds(new BlockPos(x - 1, 64, z - 1))
            && world.getWorldBorder().isWithinBounds(new BlockPos(x + 1, 64, z + 1));
    }

    /** The allowed column of a chunk that is closest to its center, or null if there is none. */
    static BlockPos column(ChunkPos chunk) {
        BlockPos best = null;
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                BlockPos pos = new BlockPos(chunk.getMinBlockX() + x, 64, chunk.getMinBlockZ() + z);
                if (allowed(pos.getX(), pos.getZ())
                    && (best == null || toCenter(chunk, pos) < toCenter(chunk, best))) best = pos;
            }
        }
        return best;
    }

    private static int toCenter(ChunkPos chunk, BlockPos pos) {
        return Math.abs(pos.getX() - chunk.getMinBlockX() - 8) + Math.abs(pos.getZ() - chunk.getMinBlockZ() - 8);
    }

    /**
     * The next point generated earlier that is still allowed, or null if there is none. A point too close to a current one
     * stays in the list, for later.
     */
    static BlockPos unpark() {
        for (ChunkPos chunk : new ArrayList<>(parked)) {
            if (close(chunk)) continue;
            parked.remove(chunk);
            BlockPos pos = column(chunk);
            if (pos != null) return pos;
        }
        return null;
    }

    /** Keeps spots apart, but less so when the spawn radius is small. */
    static boolean close(ChunkPos center) {
        int gap = Math.min(2 * Settings.radius() + 1, Math.max(1, spawnRadius() / 32));
        for (Spot other : spots) {
            if (Math.max(Math.abs(other.c.x - center.x), Math.abs(other.c.z - center.z)) < gap) return true;
        }
        return false;
    }

    /** Forgets the points that are not allowed any more, after a change of world spawn, radius or border. */
    static void check() {
        BlockPos spawn = world.getSharedSpawnPos();
        int radius = world.getServer().getSpawnRadius(world);
        if (!spawn.equals(knownSpawn) || radius != knownRadius) {
            // The reason of the failed tries may be gone: do not finish a long pause.
            knownSpawn = spawn;
            knownRadius = radius;
            fails = series = pause = 0;
        }
        if (pause == 0) noPlace = false;
        boolean changed = false;
        for (Spot spot : new ArrayList<>(spots)) {
            if (spot.pos == null || allowed(spot.pos.getX(), spot.pos.getZ())) continue;
            release(spot);
            spots.remove(spot);
            changed = true;
        }
        if (changed) save();
    }

    /** Picks a random column inside the spawn radius and the world border, avoiding oceans and rivers. */
    static BlockPos pick() {
        BlockPos origin = world.getSharedSpawnPos();
        int radius = spawnRadius();
        for (int i = 0; i < 64; i++) {
            int x = origin.getX() + RND.nextInt(2 * radius + 1) - radius;
            int z = origin.getZ() + RND.nextInt(2 * radius + 1) - radius;
            if (!allowed(x, z)) continue;
            // Asks the biome provider directly, so no chunk is generated here.
            Holder<Biome> biome = world.getChunkSource().getGenerator().getBiomeSource().getNoiseBiome(
                ((x >> 4) << 2) + 2, 16, ((z >> 4) << 2) + 2, world.getChunkSource().randomState().sampler());
            if (!biome.is(BiomeTags.IS_OCEAN) && !biome.is(BiomeTags.IS_RIVER)) {
                return new BlockPos(x, 64, z);
            }
        }
        return null;
    }

    /** True if a player fits here: nothing in the way, no fluid, nothing harmful, and a solid block below. */
    static boolean free(ServerLevel level, BlockPos pos) {
        double x = pos.getX() + .5;
        double y = pos.getY();
        double z = pos.getZ() + .5;
        return level.noCollision(new AABB(x - .3, y, z - .3, x + .3, y + 1.8, z + .3))
            && level.getFluidState(pos).isEmpty()
            && level.getFluidState(pos.above()).isEmpty()
            && !harmful(level, pos.below()) && !harmful(level, pos) && !harmful(level, pos.above())
            && level.getBlockState(pos.below()).blocksMotion();
    }

    /** Fire, lava, magma, cactus and so on: the same rule as when the game chooses a place next to a bed. */
    private static boolean harmful(ServerLevel level, BlockPos pos) {
        return EntityType.PLAYER.isBlockDangerous(level.getBlockState(pos));
    }

    /** Looks for a safe position in the center chunk of a spot, starting from its chosen column. */
    static BlockPos find(ServerLevel level, Spot spot) {
        ChunkPos chunk = spot.c;
        int sea = level.getChunkSource().getGenerator().getSeaLevel();
        List<int[]> columns = new ArrayList<>();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                int[] column = {chunk.getMinBlockX() + x, chunk.getMinBlockZ() + z};
                if (allowed(column[0], column[1])) columns.add(column);
            }
        }
        columns.sort(Comparator.comparingInt(column -> Math.abs(column[0] - spot.x) + Math.abs(column[1] - spot.z)));
        for (int[] column : columns) {
            BlockPos pos = SpawnAccess.kneaxy$find(level, column[0], column[1]);
            if (pos != null && pos.getY() >= sea - 1 && free(level, pos)) return pos.immutable();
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
            if (spot.first) world.getChunkSource().removeRegionTicket(TICKET, spot.c, FIRST, spot);
        }
        spot.first = false;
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
        // Also called while the world is being prepared and while the server closes: only work in between.
        if (!ON || !server.isReady() || server.isStopped()) return;
        if (known != server) start(server);
        if (world == null) return;

        respawning = false;
        for (Iterator<Old> iterator = old.iterator(); iterator.hasNext();) {
            Old used = iterator.next();
            if (--used.ticks <= 0) {
                release(used.s);
                iterator.remove();
            }
        }
        if (++checks % 100 == 0) {
            Settings.reload();
            check();
            if (unsaved || unread) save();
        }
        // In Adventure mode points are not used: they are released like extra points, and come back with Survival.
        int wanted = normal(world) ? wanted() : 0;
        if (spots.size() <= wanted) {
            extra = 0;
        } else if (++extra >= KEEP_EXTRA) {
            extra = 0;
            while (spots.size() > wanted && park()) {}
        }
        Line.serve();
        if (!Line.isEmpty()) {
            hurry();
            return;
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
            // Points generated earlier come first.
            BlockPos column = unpark();
            boolean saved = column != null;
            if (!saved) column = pick();
            if (column == null) {
                pause = 1200;
                noPlace = true;
                return;
            }
            if (close(new ChunkPos(column))) {
                pause = 20;
                return;
            }
            spots.add(spot = new Spot(column));
            spot.saved = saved;
        }

        // Go faster when nobody is online.
        advance(spot, world.getServer().getPlayerCount() == 0 ? 16 : 3, Integer.MAX_VALUE);
    }

    /** Chunks around a player needed to appear: with these, the player lands on terrain that already exists. */
    static boolean good(Spot spot) {
        if (spot.pos == null || spot.reserved() || spot.held.size() < NEAR || !loaded(spot.c)) return false;
        if (spot.ready) return true;
        for (ChunkPos chunk : spot.wait) {
            if (Math.max(Math.abs(chunk.x - spot.c.x), Math.abs(chunk.z - spot.c.z)) <= 1 && !loaded(chunk)) return false;
        }
        return true;
    }

    /**
     * Players are waiting: prepares several places at the same time, and only what is needed to appear there. The rest is
     * done once the line is empty. The number of points still never goes above the setting.
     */
    static void hurry() {
        int busy = 0;
        int good = 0;
        for (Spot spot : new ArrayList<>(spots)) {
            if (spot.reserved()) continue;
            if (!good(spot)) {
                busy++;
                rush(spot);
            } else {
                good++;
            }
        }
        int together = Math.max(1, Math.min(4, Settings.threads() / 2));
        while (!noPlace && busy < together && good + busy < Line.size() && spots.size() < Settings.most()) {
            BlockPos column = unpark();
            boolean saved = column != null;
            for (int i = 0; i < 16 && (column == null || close(new ChunkPos(column))); i++) column = pick();
            if (column == null || close(new ChunkPos(column))) return;
            Spot spot = new Spot(column);
            spot.saved = saved;
            spots.add(spot);
            rush(spot);
            busy++;
        }
    }

    /** The closer this ticket is to the one of a player, the sooner the game generates the chunk. */
    static final int FIRST = 2;

    private static void rush(Spot spot) {
        if (!spot.first) {
            spot.first = true;
            world.getChunkSource().addRegionTicket(TICKET, spot.c, FIRST, spot);
        }
        advance(spot, NEAR, NEAR);
    }

    /** Does the next step of a spot, with at most max chunks at the same time and limit chunks in total. */
    private static void advance(Spot spot, int max, int limit) {
        if (spot.wait.removeIf(Apparition::loaded) || spot.wait.isEmpty()) {
            spot.idle = 0;
        } else if (++spot.idle >= STUCK) {
            // When the generation of a chunk fails, the game never loads it.
            release(spot);
            spots.remove(spot);
            save();
            LOG.warn(
                "[Instant Spawn Points] Chunks near {} {} did not load for 10 minutes, trying another place",
                spot.c.getMinBlockX(), spot.c.getMinBlockZ());
            return;
        }
        if (spot.pos == null) {
            // Check the center chunk alone first: if it is not suitable, almost nothing was generated.
            if (spot.held.isEmpty()) {
                hold(spot.todo.remove(0), spot);
                return;
            }
            if (!spot.wait.isEmpty()) return;
            spot.pos = find(world, spot);
            if (spot.pos == null) {
                release(spot);
                spots.remove(spot);
                if (++fails >= 60) {
                    fails = 0;
                    series = Math.min(series + 1, 12);
                    pause = 6000 * series;
                    noPlace = true;
                    LOG.warn("[Instant Spawn Points] No valid spot after 60 tries, pausing for {} minutes", 5 * series);
                }
                return;
            }
            fails = series = 0;
            save();
        }

        while (spot.wait.size() < max && spot.held.size() < limit && !spot.todo.isEmpty()) hold(spot.todo.remove(0), spot);
        if (spot.todo.isEmpty() && spot.wait.isEmpty()) {
            spot.ready = true;
            LOG.info(
                "[Instant Spawn Points] Spawn point ready at {} {} {} ({} chunks, {} s)",
                spot.pos.getX(), spot.pos.getY(), spot.pos.getZ(),
                spot.held.size(), (System.nanoTime() - spot.t) / 1000000000L);
        }
    }

    /**
     * Chooses a prepared point for a player. The point is not used up here, because a returning player is moved back to
     * their saved position afterwards.
     *
     * @return the place to use, or null if the vanilla search is needed
     */
    public static BlockPos place(ServerPlayer player, ServerLevel level, BlockPos spawn) {
        if (!ON || world == null || level != world || !level.getServer().isReady() || !normal(level)) {
            return null;
        }
        // Fake players made by other mods are not real new players: do not use a point for them.
        if (player.getClass() != ServerPlayer.class) {
            return level.getSharedSpawnPos();
        }
        // The game moves this player right after: a search here would be lost time.
        if (respawning && player.connection == null) return spawn;
        UUID id = player.getUUID();
        boolean returning = player.connection == null && Line.saved(id);
        // The point kept for this player, then finished points, then good enough ones, then any known position.
        for (int pass = 0; pass < 4; pass++) {
            for (Spot spot : new ArrayList<>(spots)) {
                if (spot.pos == null || !loaded(spot.c)) continue;
                boolean own = spot.reserved() && id.equals(spot.owner);
                // A returning player is moved away right after, so this does not take the point of anybody.
                if (spot.reserved() && !own && !(returning && pass == 3)) continue;
                if (pass == 0 && !own || pass == 1 && !spot.ready || pass == 2 && !good(spot)) continue;
                if (!allowed(spot.pos.getX(), spot.pos.getZ()) || !free(level, spot.pos)) {
                    BlockPos other = find(level, spot);
                    if (other == null) {
                        old.add(new Old(spot));
                        spots.remove(spot);
                        continue;
                    }
                    spot.pos = other;
                }
                return spot.pos;
            }
        }
        LOG.info("[Instant Spawn Points] No point ready, using the vanilla search");
        return null;
    }

    /** Marks a point as used when a player really appears on it. */
    public static void arrived(ServerPlayer player) {
        if (world == null) return;
        // This player is somewhere now, on the point or elsewhere, for example on a bed.
        for (Spot spot : spots) if (player.getUUID().equals(spot.owner)) spot.owner = null;
        if (player.serverLevel() != world) return;
        // The closest one: with a small spawn radius, two points can be next to each other.
        Spot reached = null;
        double best = 2;
        for (Spot spot : spots) {
            if (spot.pos == null) continue;
            // The game moves a player up when something is in the way, so being higher is accepted.
            if (player.getY() <= spot.pos.getY() - 4) continue;
            double distance = Math.max(
                Math.abs(player.getX() - spot.pos.getX() - .5),
                Math.abs(player.getZ() - spot.pos.getZ() - .5));
            if (distance >= best) continue;
            best = distance;
            reached = spot;
        }
        if (reached == null) return;
        spots.remove(reached);
        old.add(new Old(reached));
        if (unread) used.add(reached.c);
        save();
        LOG.info("[Instant Spawn Points] Spawn point used, preparing the next one");
    }
}
