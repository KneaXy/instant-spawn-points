package fr.kneaxy.apparition;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldProvider;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.BiomeDictionary;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLServerStartedEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppingEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Keeps random spawn points ready, with the terrain around them already generated.
 *
 * <p>In 1.12.2 chunks are generated on the server thread, so at most one is made per tick when somebody is online. A server
 * with time left does it in that time. A server that is always late only prepares the centers, with a small share of its time.
 *
 * <p>A few points get a good center first, then all the others, because a center alone already avoids most of the wait. Once a point is
 * finished, only its center stays loaded: the rest is on the disk, already generated.
 */
@Mod(modid = "kneaxyapparition", name = "Instant Spawn Points", version = "1.3.1", acceptableRemoteVersions = "*",
    acceptedMinecraftVersions = "[1.12.2]")
public final class Apparition {
    static final Logger LOG = LogManager.getLogger("Instant Spawn Points");

    /** Not final: the test bench compares on and off in the same game. */
    public static volatile boolean ON = Boolean.parseBoolean(System.getProperty("kneaxyapparition.actif", "true"));

    /** Radius that stays loaded once a point is ready. The rest is on disk, already generated. */
    public static volatile int KEEP = Math.max(1, Integer.getInteger("kneaxyapparition.garde", 1));

    /** Chunks prepared around every point before the rest: 49 = 7 x 7. With 5 x 5, players waited several seconds in RLCraft. */
    static final int ZONE = Math.max(9, Integer.getInteger("kneaxyapparition.zone", 49));

    /** Ticks before the points that are not needed any more are unloaded. Their place is remembered. */
    static int parkAfter = 6000;

    /** Chunks a point needs before a waiting player can use it. With 5 x 5, players appeared sooner but waited 10 s for the terrain. */
    static final int ENOUGH = Math.max(9, Integer.getInteger("kneaxyapparition.assez", 49));

    /** Milliseconds per tick used to prepare points while players are waiting on the death screen. 50 was too slow for the last ones in RLCraft, 300 was not better. */
    static final int SHARE = Math.max(1, Integer.getInteger("kneaxyapparition.effort", 150));

    /** No valid place was found for a while: nobody has to wait for one. */
    static boolean noPlace;

    public static final class Spot {
        final ChunkPos c;
        final int x;
        final int z;
        final List<ChunkPos> todo = new ArrayList<>();
        final List<ChunkPos> held = new ArrayList<>();
        BlockPos pos;
        public boolean ready;
        /** Radius already generated, including before a restart. 0 = not finished. */
        int done;
        /** Ticks left before the chunks are released, once the point is used. */
        int left = 600;
        /** Already in the saved list, even if the place has to be checked again. */
        boolean known;
        /** The player being created for whom this point is kept, until it is known where this player really appears. */
        WeakReference<EntityPlayer> owner;
        long until;
        boolean asked;
        final long start = System.nanoTime();
        final int total;

        Spot(int x, int z, int radius) {
            this.x = x;
            this.z = z;
            this.total = radius;
            this.c = new ChunkPos(x >> 4, z >> 4);
            for (int i = -radius; i <= radius; i++) {
                for (int j = -radius; j <= radius; j++) todo.add(new ChunkPos(c.field_77276_a + i, c.field_77275_b + j));
            }
            todo.sort(Comparator.comparingInt(chunk -> distance(chunk, c)));
        }

        boolean reserved() {
            return owner != null && owner.get() != null && System.nanoTime() - until < 0;
        }

        boolean isFor(EntityPlayer player) {
            return owner != null && owner.get() == player;
        }
    }

    static WorldServer world;
    public static final List<Spot> spots = new ArrayList<>();
    static final List<Spot> old = new ArrayList<>();
    /** Known places that are not loaded, used again before looking for new ones. */
    static final List<Spot> parked = new ArrayList<>();
    static int surplus;
    static String area = "";
    /** False when another mod removed or replaced the spawn search: then nothing is prepared or saved. */
    static boolean hooked;
    private static boolean probing;
    /** Player being created right now. The game asks for its spawn point just after. */
    private static EntityPlayer building;
    static final Random RND = new Random();
    static int fails;
    static int pause;
    static long tickStart;
    static int checks;
    /** The saved points could not be read: the file is left alone. */
    static boolean unread;
    /** Milliseconds that a late server still allows. Goes below zero after a slow chunk, until this is paid back. */
    static double credit;
    static long lastWork;

    static int distance(ChunkPos a, ChunkPos b) {
        return Math.max(Math.abs(a.field_77276_a - b.field_77276_a), Math.abs(a.field_77275_b - b.field_77275_b));
    }

    @Mod.EventHandler
    public void started(FMLServerStartedEvent event) {
        clear();
        world = net.minecraftforge.common.DimensionManager.getWorld(0);
        if (!world.func_73046_m().func_71262_S()) {
            world = null;
            return;
        }
        if (!registered) MinecraftForge.EVENT_BUS.register(this);
        registered = true;
        Settings.reload();
        probe();
        if (!hooked) {
            LOG.error("The spawn search does not reach this mod, maybe because of another mod. No spawn point will be prepared.");
            return;
        }
        if (ON) read();
        LOG.info("Ready: enabled={} points={} radius={} restored={}", ON, wanted(), Settings.radius(), parked.size());
    }

    /** Asks the game for a spawn point once, to see whether the question comes to this mod. */
    static void probe() {
        hooked = false;
        probing = true;
        try {
            WorldProvider.class.getMethod("getRandomizedSpawnPoint").invoke(world.field_73011_w);
        } catch (ReflectiveOperationException error) {
            LOG.error("Could not check the spawn search", error);
        } finally {
            probing = false;
        }
    }

    private boolean registered;

    @Mod.EventHandler
    public void stopping(FMLServerStoppingEvent event) {
        save();
        clear();
        world = null;
    }

    static void clear() {
        spots.clear();
        old.clear();
        parked.clear();
        building = null;
        Respawn.line.clear();
        noPlace = false;
        fails = pause = surplus = 0;
        credit = 0;
        lastWork = System.nanoTime();
    }

    static int wanted() {
        return Settings.points(world.func_73046_m().func_184103_al().func_72394_k());
    }

    /** Points to keep ready now: none when the game does not use a random spawn point. */
    static int target() {
        return hooked && normal() && !world.field_73011_w.func_177495_o() && fuzz() != 0 ? wanted() : 0;
    }

    static Path file() {
        return world.func_72860_G().func_75765_b().toPath().resolve("data").resolve("kneaxy_apparition.txt");
    }

    /** Reads the points saved before the last stop: center chunk, then the radius already generated around it. */
    static void read() {
        unread = false;
        boolean strange = false;
        try {
            for (String line : Files.readAllLines(file(), StandardCharsets.ISO_8859_1)) {
                if (line.isEmpty()) continue;
                if (!line.matches("-?\\d{1,8} -?\\d{1,8} \\d{1,2}")) {
                    strange = true;
                    continue;
                }
                if (parked.size() >= 40) break;
                String[] parts = line.split(" ");
                BlockPos column = column(new ChunkPos(Integer.parseInt(parts[0]), Integer.parseInt(parts[1])));
                if (column == null) continue;
                // Not loaded yet: that is done when the point is needed.
                Spot spot = new Spot(column.func_177958_n(), column.func_177952_p(), 0);
                spot.done = Integer.parseInt(parts[2]);
                parked.add(spot);
            }
            if (strange) {
                LOG.warn("Some saved spawn points could not be understood. The old list is kept in kneaxy_apparition.bak");
                Files.copy(file(), file().resolveSibling("kneaxy_apparition.bak"), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (NoSuchFileException error) {
            // Nothing saved yet.
        } catch (IOException error) {
            unread = true;
            LOG.error("Could not read the saved spawn points", error);
        }
    }

    /** Center of a chunk, or the closest allowed column in it. */
    static BlockPos column(ChunkPos chunk) {
        BlockPos best = null;
        int found = 99;
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                int away = Math.abs(x - 8) + Math.abs(z - 8);
                int realX = (chunk.field_77276_a << 4) + x;
                int realZ = (chunk.field_77275_b << 4) + z;
                if (away >= found || !allowed(realX, realZ)) continue;
                found = away;
                best = new BlockPos(realX, 64, realZ);
            }
        }
        return best;
    }

    static void save() {
        if (world == null || !ON || !hooked || unread) return;
        List<String> lines = new ArrayList<>();
        for (Spot spot : spots) {
            if (spot.pos != null || spot.known) lines.add(spot.c.field_77276_a + " " + spot.c.field_77275_b + " " + spot.done);
        }
        for (Spot spot : parked) lines.add(spot.c.field_77276_a + " " + spot.c.field_77275_b + " " + spot.done);
        try {
            // Write to a temporary file first, so a crash cannot leave a half-written list.
            Path file = file();
            Files.createDirectories(file.getParent());
            Path temporary = file.resolveSibling("kneaxy_apparition.tmp");
            Files.write(temporary, lines, StandardCharsets.US_ASCII);
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException error) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException error) {
            LOG.error("Could not save the spawn points", error);
        }
    }

    /** Keeps points apart, but less so when the spawn radius is small. */
    static boolean close(ChunkPos center) {
        int gap = Math.min(2 * Settings.radius() + 1, Math.max(1, fuzz() / 64));
        for (Spot other : spots) if (distance(other.c, center) < gap) return true;
        return false;
    }

    /** Forgets the points that are not allowed any more, after a change of world spawn, radius or border. */
    static void check() {
        boolean changed = false;
        String now = fuzz() + " " + world.func_175694_M();
        if (!now.equals(area)) pause = 0;
        if (pause == 0) noPlace = false;
        area = now;
        for (Spot spot : new ArrayList<>(spots)) {
            if (spot.pos == null ? allowed(spot.x, spot.z) : allowed(spot.pos.func_177958_n(), spot.pos.func_177952_p())) continue;
            release(spot, -1);
            spots.remove(spot);
            changed = true;
        }
        if (changed) save();
    }

    /** The random search is not used in Adventure mode. */
    static boolean normal() {
        return world.func_72912_H().func_76077_q() != GameType.ADVENTURE;
    }

    /** Width of the spawn area, computed like Forge for 1.12.2: the spawnRadius game rule is the full width there. 0 = no random search. */
    static int fuzz() {
        int width;
        try {
            width = (Integer) WorldType.class.getMethod("getSpawnFuzz", WorldServer.class, MinecraftServer.class)
                .invoke(world.func_175624_G(), world, world.func_73046_m());
        } catch (ReflectiveOperationException error) {
            width = Math.max(0, world.func_73046_m().func_184108_a(world));
        }
        BlockPos origin = world.func_175694_M();
        width = (int) Math.min(width, Math.floor(world.func_175723_af().func_177729_b(origin.func_177958_n(), origin.func_177952_p())));
        return width == 0 ? 0 : Math.max(2, width);
    }

    /** Same limits as Forge, which picks between half - width + 1 and half. */
    static boolean allowed(int x, int z) {
        BlockPos origin = world.func_175694_M();
        int width = fuzz();
        int half = width / 2;
        long awayX = (long) x - origin.func_177958_n();
        long awayZ = (long) z - origin.func_177952_p();
        return awayX <= half && awayX > half - width && awayZ <= half && awayZ > half - width
            && world.func_175723_af().func_177746_a(new BlockPos(x - 1, 64, z - 1))
            && world.func_175723_af().func_177746_a(new BlockPos(x + 1, 64, z + 1));
    }

    /** Picks a random column on land. Only asks for the biome, so nothing is generated here. */
    static BlockPos pick() {
        BlockPos origin = world.func_175694_M();
        int width = fuzz();
        if (width == 0) return null;
        for (int i = 0; i < 64; i++) {
            int x = origin.func_177958_n() + width / 2 - RND.nextInt(width);
            int z = origin.func_177952_p() + width / 2 - RND.nextInt(width);
            if (!allowed(x, z) || close(new ChunkPos(x >> 4, z >> 4))) continue;
            Biome biome = world.func_72959_q().func_180631_a(new BlockPos(x, 64, z));
            if (!BiomeDictionary.hasType(biome, BiomeDictionary.Type.OCEAN) && !BiomeDictionary.hasType(biome, BiomeDictionary.Type.RIVER)) {
                return new BlockPos(x, 64, z);
            }
        }
        return null;
    }

    private static boolean harmful(BlockPos pos) {
        Block block = world.func_180495_p(pos).func_177230_c();
        Material material = world.func_180495_p(pos).func_185904_a();
        return material == Material.field_151587_i || material == Material.field_151581_o
            || material == Material.field_151584_j || block == Blocks.field_150434_aF || block == Blocks.field_189877_df;
    }

    private static boolean dry(BlockPos pos) {
        return !world.func_180495_p(pos).func_185904_a().func_76224_d();
    }

    static boolean free(BlockPos pos) {
        double x = pos.func_177958_n() + .5;
        double y = pos.func_177956_o();
        double z = pos.func_177952_p() + .5;
        return world.func_184144_a(null, new AxisAlignedBB(x - .3, y, z - .3, x + .3, y + 1.8, z + .3)).isEmpty()
            && dry(pos) && dry(pos.func_177984_a())
            && !harmful(pos.func_177977_b()) && !harmful(pos) && !harmful(pos.func_177984_a())
            && world.func_180495_p(pos.func_177977_b()).func_185904_a().func_76230_c()
            // Something must really hold the player: an open fence gate is solid for the game, but players fall through it.
            && !world.func_184144_a(null, new AxisAlignedBB(x - .3, y - 1, z - .3, x + .3, y, z + .3)).isEmpty()
            && world.func_72872_a(EntityPlayer.class, new AxisAlignedBB(x - .5, y, z - .5, x + .5, y + 2, z + .5)).isEmpty();
    }

    /** Looks for a safe place in the center chunk, starting from the chosen column. */
    static BlockPos find(Spot spot) {
        List<int[]> columns = new ArrayList<>();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) columns.add(new int[] {(spot.c.field_77276_a << 4) + x, (spot.c.field_77275_b << 4) + z});
        }
        columns.sort(Comparator.comparingInt(column -> Math.abs(column[0] - spot.x) + Math.abs(column[1] - spot.z)));
        int lowest = world.func_175624_G() == net.minecraft.world.WorldType.field_77138_c ? 1 : world.func_181545_F() - 1;
        for (int[] column : columns) {
            if (!allowed(column[0], column[1])) continue;
            BlockPos pos = world.func_175672_r(new BlockPos(column[0], 0, column[1]));
            if (pos.func_177956_o() >= lowest && free(pos)) return pos;
        }
        return null;
    }

    static boolean loaded(ChunkPos chunk) {
        return world.func_72863_F().func_73149_a(chunk.field_77276_a, chunk.field_77275_b);
    }

    /** Keeps the chunks of a spot loaded: reading a chunk this way cancels its unloading. Creatures there live as usual. */
    static void touch(Spot spot) {
        ChunkProviderServer chunks = world.func_72863_F();
        for (Iterator<ChunkPos> iterator = spot.held.iterator(); iterator.hasNext();) {
            ChunkPos chunk = iterator.next();
            if (chunks.func_186026_b(chunk.field_77276_a, chunk.field_77275_b) == null) {
                iterator.remove();
                // Something else unloaded it: load it again.
                spot.todo.add(chunk);
                spot.ready = false;
            }
        }
    }

    /** Lets the game unload the chunks farther than a distance, unless a player or something else needs them. */
    static void release(Spot spot, int keep) {
        ChunkProviderServer chunks = world.func_72863_F();
        for (Iterator<ChunkPos> iterator = spot.held.iterator(); iterator.hasNext();) {
            ChunkPos pos = iterator.next();
            if (distance(pos, spot.c) <= keep) continue;
            iterator.remove();
            if (loaded(pos) && !world.func_184164_w().func_152621_a(pos.field_77276_a, pos.field_77275_b)) {
                chunks.func_189549_a(chunks.func_186026_b(pos.field_77276_a, pos.field_77275_b));
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void tick(TickEvent.ServerTickEvent event) {
        if (world == null) return;
        if (event.phase == TickEvent.Phase.START) {
            tickStart = System.nanoTime();
            for (Iterator<Spot> iterator = old.iterator(); iterator.hasNext();) {
                Spot spot = iterator.next();
                if (--spot.left <= 0) {
                    release(spot, -1);
                    iterator.remove();
                } else {
                    touch(spot);
                }
            }
            for (Spot spot : spots) touch(spot);
            surplus = spots.size() > target() ? surplus + 1 : 0;
            if (surplus > parkAfter) park();
            if (++checks % 100 == 0) {
                Settings.reload();
                check();
            }
        } else {
            returning();
            Respawn.serve();
            if (!ON || !hooked) return;
            if (Respawn.line.isEmpty()) {
                work();
            } else {
                hurry();
                Respawn.serve();
            }
        }
    }

    /** Unloads the points that are not needed any more, the least finished first, and remembers their place. */
    static void park() {
        surplus = 0;
        List<Spot> extra = new ArrayList<>(spots);
        extra.sort(Comparator.comparingInt(spot -> spot.ready ? 0 : -1 - spot.todo.size()));
        for (Spot spot : extra) {
            if (spots.size() <= target()) break;
            if (spot.reserved()) continue;
            release(spot, -1);
            spots.remove(spot);
            if ((spot.pos != null || spot.known) && parked.size() < 20) parked.add(spot);
        }
        save();
    }

    /** A player who already has a saved position does not need the point given when this player was created. */
    static void returning() {
        for (Spot spot : spots) {
            if (!spot.asked) continue;
            spot.asked = false;
            EntityPlayer player = spot.owner == null ? null : spot.owner.get();
            if (player != null && Files.exists(world.func_72860_G().func_75765_b().toPath().resolve("playerdata")
                .resolve(player.func_110124_au() + ".dat"))) spot.owner = null;
        }
    }

    private static double spent() {
        return (System.nanoTime() - tickStart) / 1e6;
    }

    /** Uses the time left in this tick, then rests if it took too long, so the server can catch up. */
    static void work() {
        long now = System.nanoTime();
        credit = Math.min(50, credit + (now - lastWork) / 1e6 * Integer.getInteger("kneaxyapparition.part", Settings.latePercent) / 100);
        lastWork = now;
        if (pause > 0) {
            pause--;
            return;
        }
        boolean empty = world.func_73046_m().func_184103_al().func_72394_k() == 0;
        double limit = empty ? 40 : 20;
        boolean late = spent() > limit;
        if (late && credit <= 0 || target() == 0) return;
        Spot spot = null;
        for (Spot candidate : spots) if (candidate.pos == null) spot = candidate;
        // A slow server must not start every point and finish none: a few good ones come first.
        if (spot == null) {
            int good = 0;
            for (Spot candidate : spots) if (candidate.ready || candidate.held.size() >= ZONE) good++;
            if (good < Math.min(Settings.minPoints, wanted())) {
                for (Spot candidate : spots) {
                    if (!candidate.ready && candidate.held.size() < ZONE && (spot == null || candidate.held.size() > spot.held.size())) spot = candidate;
                }
            }
        }
        // Centers first, then a wider zone for each point, then the terrain around the oldest unfinished point.
        if (spot == null && spots.size() >= wanted()) {
            for (Spot candidate : spots) if (!candidate.ready && candidate.held.size() < ZONE && spot == null) spot = candidate;
            // The rest waits for free time: on a late server, it would slow everybody down for a long time.
            if (!late) for (Spot candidate : spots) if (!candidate.ready && spot == null) spot = candidate;
            if (spot == null) return;
        }
        if (spot == null) spot = create();
        if (spot == null) return;
        double before = spent();
        do {
            step(spot);
        } while (empty && !spot.todo.isEmpty() && spots.contains(spot) && spent() < limit);
        if (late) credit -= spent() - before;
        else pause = Math.max(pause, (int) Math.ceil((spent() - 50) / 25));
    }

    /** Starts a new point, from a remembered place if there is one. */
    private static Spot create() {
        Spot spot = null;
        while (spot == null && !parked.isEmpty()) {
            Spot saved = parked.remove(0);
            if (!allowed(saved.x, saved.z) || close(saved.c)) continue;
            // Already on the disk: only the center has to be loaded again.
            spot = new Spot(saved.x, saved.z, saved.done >= Settings.radius() ? KEEP : Settings.radius());
            spot.done = saved.done;
            spot.known = true;
        }
        if (spot == null) {
            BlockPos column = pick();
            if (column == null) {
                pause = 1200;
                noPlace = true;
                return null;
            }
            spot = new Spot(column.func_177958_n(), column.func_177952_p(), Settings.radius());
        }
        spots.add(spot);
        return spot;
    }

    /** Enough terrain for a player to appear here now. */
    private static boolean good(Spot spot) {
        return spot.pos != null && !spot.reserved() && (spot.ready || spot.held.size() >= ENOUGH) && loaded(spot.c);
    }

    static boolean good() {
        for (Spot spot : spots) if (good(spot)) return true;
        return false;
    }

    /** Players are waiting: finishes one point at a time, even on a late server. The closest to the end comes first. */
    static void hurry() {
        long start = System.nanoTime();
        do {
            Spot best = null;
            for (Spot spot : spots) {
                if (spot.ready || spot.reserved() || good(spot)) continue;
                if (best == null || spot.held.size() > best.held.size()) best = spot;
            }
            if (best == null) best = create();
            if (best == null) return;
            step(best);
        } while (!good() && !noPlace && System.nanoTime() - start < SHARE * 1_000_000L);
    }

    private static void step(Spot spot) {
        if (!spot.todo.isEmpty()) {
            ChunkPos chunk = spot.todo.remove(0);
            world.func_72863_F().func_186025_d(chunk.field_77276_a, chunk.field_77275_b);
            spot.held.add(chunk);
        }
        // The first 9 chunks finish the center one, trees and structures included. Then it can be checked.
        if (spot.pos == null && spot.held.size() >= 9) {
            spot.pos = find(spot);
            if (spot.pos == null) {
                release(spot, -1);
                spots.remove(spot);
                if (spot.known) save();
                if (++fails >= 60) {
                    fails = 0;
                    pause = 6000;
                    noPlace = true;
                    LOG.warn("No valid spot after 60 tries, pausing for 5 minutes");
                }
                return;
            }
            fails = 0;
            save();
        }
        if (spot.todo.isEmpty() && spot.pos != null) {
            spot.ready = true;
            spot.done = Math.max(spot.done, spot.total);
            save();
            int count = spot.held.size();
            release(spot, KEEP);
            LOG.info("Spawn point ready at {} {} {} ({} chunks, {} s)", spot.pos.func_177958_n(), spot.pos.func_177956_o(),
                spot.pos.func_177952_p(), count, (System.nanoTime() - spot.start) / 1000000000L);
        }
    }

    /**
     * Called by the game when it creates a player: new player, respawn, but also a player who has a bed or a saved
     * position and will be moved there right after. So the point is only used up when somebody really appears on it.
     *
     * @return null to keep the vanilla search
     */
    public static BlockPos point(WorldProvider provider) {
        if (world == null || world.field_73011_w != provider || !world.func_73046_m().func_152345_ab()) return null;
        if (probing) {
            hooked = true;
            return world.func_175694_M();
        }
        EntityPlayer player = building;
        building = null;
        // No player is being created: another mod wants a random place, and must not always get the same one.
        if (player == null || !ON || target() == 0) return null;
        // Some mods create fake players, which never appear anywhere. They get a place, but do not keep it.
        boolean real = player.getClass() == EntityPlayerMP.class;
        for (int pass = 0; pass < 2; pass++) {
            List<Spot> best = new ArrayList<>(spots);
            best.sort(Comparator.comparingInt(spot -> spot.todo.size()));
            for (Spot spot : best) {
                if (spot.pos == null || pass == 0 && !spot.ready || !loaded(spot.c)) continue;
                if (spot.reserved()) {
                    if (real) continue;
                    return spot.pos;
                }
                if (!allowed(spot.pos.func_177958_n(), spot.pos.func_177952_p()) || !free(spot.pos)) {
                    BlockPos other = find(spot);
                    if (other == null) {
                        spot.left = 1;
                        old.add(spot);
                        spots.remove(spot);
                        save();
                        continue;
                    }
                    spot.pos = other;
                }
                if (real) {
                    spot.owner = new WeakReference<>(player);
                    spot.until = System.nanoTime() + 120_000_000_000L;
                    spot.asked = true;
                }
                return spot.pos;
            }
        }
        return null;
    }

    @SubscribeEvent
    public void constructing(EntityEvent.EntityConstructing event) {
        if (world != null && event.getEntity() instanceof EntityPlayerMP && world.func_73046_m().func_152345_ab()) {
            building = (EntityPlayer) event.getEntity();
        }
    }

    static void arrived(EntityPlayer player) {
        if (world == null) return;
        Spot used = null;
        for (Spot spot : spots) {
            boolean own = spot.isFor(player);
            // This player is now somewhere, on this point or elsewhere, for example on a bed: the point is not kept for anybody.
            if (own) spot.owner = null;
            if (player.field_70170_p != world || spot.pos == null || spot.reserved()) continue;
            // The height is not checked: the game moves a player up when something is in the way.
            if (Math.abs(player.field_70165_t - spot.pos.func_177958_n() - .5) < 2
                && Math.abs(player.field_70161_v - spot.pos.func_177952_p() - .5) < 2 && (own || used == null)) used = spot;
        }
        if (used == null) return;
        spots.remove(used);
        old.add(used);
        save();
        LOG.info("Spawn point used, {} chunks prepared around it, {} points left", used.ready ? "all" : used.held.size(), spots.size());
    }

    @SubscribeEvent
    public void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.player instanceof EntityPlayerMP && ((EntityPlayerMP) event.player).field_71135_a != null) {
            Login.joined(((EntityPlayerMP) event.player).field_71135_a.field_147371_a);
        }
        arrived(event.player);
    }

    @SubscribeEvent
    public void respawn(PlayerEvent.PlayerRespawnEvent event) {
        arrived(event.player);
    }
}