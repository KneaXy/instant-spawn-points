package fr.kneaxy.apparition;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraftforge.fml.loading.FMLPaths;

/**
 * Config file, and the rule that decides how many spawn points are kept ready.
 *
 * <p>The file is read here instead of using Forge's config system: in 1.16.5, Forge can silently stop noticing changes
 * made to config files while the game is running. Everything runs on the server thread.
 */
final class Settings {
    /** A whole number that can be changed in the file or with the command. */
    static final class Entry {
        final int initial;
        final int min;
        final int max;
        final String label;
        final String comment;
        int value;

        Entry(int initial, int min, int max, String label, String comment) {
            this.value = this.initial = initial;
            this.min = min;
            this.max = max;
            this.label = label;
            this.comment = comment;
        }
    }

    /** Settings by name, in the order of the file and of the command. */
    static final Map<String, Entry> ENTRIES = new LinkedHashMap<>();

    static final Entry MIN_POINTS = add("minPoints", 1, 1, 20, "points at least",
        "Points kept ready even when nobody is online.");
    static final Entry MAX_POINTS = add("maxPoints", 5, 1, 20, "points at most",
        "The number of points never goes above this. More points use more memory.");
    static final Entry PLAYERS_PER_POINT = add("playersPerPoint", 10, 1, 1000, "players for each extra point",
        "Players online needed for each extra point.");
    static final Entry THREADS_PER_POINT = add("threadsPerPoint", 3, 1, 256, "threads for each extra point",
        "Processor threads needed for each extra point.");
    static final Entry THREADS = add("threads", 0, 0, 256, "threads (0 = automatic)",
        "Processor threads given to the server. 0 = the number Java can see.\n"
            + "Set it yourself if your host limits the processor in a way Java cannot see.");
    static final Entry CHUNK_RADIUS = add("chunkRadius", 8, 1, 16, "chunks prepared around each point",
        "Radius prepared around each point, in chunks. 8 means 17 x 17 chunks. Used for new points only.");

    private static final String HEADER =
        "# Instant Spawn Points: how many spawn points are kept ready.\n"
            + "# Easier in game: /spawnpoints shows this rule as a chart, with buttons to change it.\n"
            + "# Changes to this file are used after a few seconds, without a restart.\n"
            + "#\n"
            + "# Points = minPoints + 1 for each full group of playersPerPoint players,\n"
            + "# as long as there are also threadsPerPoint threads for each extra point.\n"
            + "#\n"
            + "# With the default values:\n"
            + "#    3 players, 1 thread   -> 1 point\n"
            + "#    7 players, 2 threads  -> 1 point\n"
            + "#   10 players, 3 threads  -> 2 points\n"
            + "#   20 players, 6 threads  -> 3 points\n"
            + "# For a fixed number, use the same value for minPoints and maxPoints.\n";

    // Java arguments from version 1.1.0. They still work, and win over the config file.
    static final Integer FIXED_POINTS = Integer.getInteger("kneaxyapparition.points");
    private static final Integer FIXED_RADIUS = Integer.getInteger("kneaxyapparition.rayon");
    /** Follows processor limits set for Java or for a container. Read once: it can be slow on Linux. */
    private static final int DETECTED_THREADS = Runtime.getRuntime().availableProcessors();

    /** Date of the file when it was last read or written, or null if there is no file. */
    private static FileTime read;

    private Settings() {}

    private static Entry add(String name, int initial, int min, int max, String label, String comment) {
        Entry entry = new Entry(initial, min, max, label, comment);
        ENTRIES.put(name, entry);
        return entry;
    }

    private static Path file() {
        return FMLPaths.CONFIGDIR.get().resolve("instant-spawn-points.toml");
    }

    /** Called when the server starts. */
    static void start() {
        read = null;
        for (Entry entry : ENTRIES.values()) entry.value = entry.initial;
        if (Files.exists(file())) reload();
        else save();
    }

    /** Reads the file again if it has changed. Missing or wrong values are ignored, and the file is left alone. */
    static void reload() {
        try {
            Path file = file();
            if (!Files.exists(file)) return;
            FileTime date = Files.getLastModifiedTime(file);
            if (date.equals(read)) return;
            read = date;
            // ISO_8859_1 accepts any byte, so an odd character in a comment is not an error.
            for (String line : Files.readAllLines(file, StandardCharsets.ISO_8859_1)) {
                String[] parts = line.split("#", 2)[0].split("=", 2);
                Entry entry = ENTRIES.get(parts[0].trim());
                if (entry == null || parts.length < 2) continue;
                try {
                    int value = Integer.parseInt(parts[1].trim());
                    if (value < entry.min || value > entry.max) throw new NumberFormatException();
                    entry.value = value;
                } catch (NumberFormatException error) {
                    Apparition.LOG.warn(
                        "[Instant Spawn Points] Wrong value in the config file: \"{}\". Use a whole number from {} to {}",
                        line.trim(), entry.min, entry.max);
                }
            }
        } catch (IOException error) {
            Apparition.LOG.error("[Instant Spawn Points] Could not read the config file", error);
        }
    }

    static void save() {
        List<String> lines = new ArrayList<>();
        lines.add(HEADER);
        for (Map.Entry<String, Entry> setting : ENTRIES.entrySet()) {
            Entry entry = setting.getValue();
            lines.add("# " + entry.comment.replace("\n", "\n# "));
            lines.add("# From " + entry.min + " to " + entry.max + ". Default: " + entry.initial);
            lines.add(setting.getKey() + " = " + entry.value + "\n");
        }
        try {
            // Write to a temporary file first, so a crash cannot leave a half-written file.
            Path file = file();
            Files.createDirectories(file.getParent());
            Path temporary = file.resolveSibling("instant-spawn-points.tmp");
            Files.write(temporary, String.join("\n", lines).getBytes(StandardCharsets.US_ASCII));
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            read = Files.getLastModifiedTime(file);
        } catch (IOException error) {
            Apparition.LOG.error("[Instant Spawn Points] Could not save the config file", error);
        }
    }

    static int threads() {
        return THREADS.value == 0 ? DETECTED_THREADS : THREADS.value;
    }

    static int radius() {
        return FIXED_RADIUS != null ? FIXED_RADIUS : CHUNK_RADIUS.value;
    }

    static int points(int players, int threads) {
        if (FIXED_POINTS != null) return FIXED_POINTS;
        int extra = Math.min(players / PLAYERS_PER_POINT.value, threads / THREADS_PER_POINT.value);
        return Math.min(Math.max(MIN_POINTS.value, MAX_POINTS.value), MIN_POINTS.value + extra);
    }
}
