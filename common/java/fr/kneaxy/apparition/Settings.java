package fr.kneaxy.apparition;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Config file, and the rule that decides how many spawn points are kept ready.
 *
 * <p>The file is read here, so it works the same way with Forge and Fabric. Everything runs on the server thread.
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
        "Points kept ready even when nobody is online, but never more than maxPoints.");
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

    static final Entry QUEUE_WAIT = add("queueWait", 15, 0, 60, "seconds in the queue at most (0 = no queue)",
        "When no point is ready, new players wait on the loading screen and dead players on the death screen,\n"
            + "first come, first served, until a point is ready. Never longer than this, in seconds. 0 = no queue.");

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
    static final Integer FIXED_POINTS = argument("kneaxyapparition.points", 20);
    private static final Integer FIXED_RADIUS = argument("kneaxyapparition.rayon", 16);
    /** Follows processor limits set for Java or for a container. Read once: it can be slow on Linux. */
    private static final int DETECTED_THREADS = Runtime.getRuntime().availableProcessors();

    /** Date of the file when it was last read or written, or null if there is no file. */
    private static FileTime read;
    /** The file exists, but the last try to read it failed. */
    static boolean unreadable;
    /** The last change could not be written to the file, so it must be written again. */
    private static boolean unsaved;
    /** The reset asked by an operator is not written yet: the old file must be replaced, not read again. */
    private static boolean resetting;

    private static Path directory;

    private Settings() {}

    /** A Java argument, brought back between 0 and its highest value. Null if it is missing or not a number. */
    private static Integer argument(String name, int max) {
        Integer value = Integer.getInteger(name);
        if (value == null) return null;
        int used = Math.max(0, Math.min(value, max));
        if (used != value) {
            Apparition.LOG.warn(
                "[Instant Spawn Points] Wrong Java argument -D{}={}: using {}. Use a whole number from 0 to {}",
                name, value, used, max);
        }
        return used;
    }

    /** The highest number always wins, so a server never keeps more points than its owner allowed. */
    static boolean contradictory() {
        return MIN_POINTS.value > MAX_POINTS.value;
    }

    private static Entry add(String name, int initial, int min, int max, String label, String comment) {
        Entry entry = new Entry(initial, min, max, label, comment);
        ENTRIES.put(name, entry);
        return entry;
    }

    private static Path file() {
        return directory.resolve("instant-spawn-points.toml");
    }

    /** False during the first moments of the server, when a console command can already arrive. */
    static boolean started() {
        return directory != null;
    }

    /** Called when the server starts. */
    static void start(Path config) {
        directory = config;
        read = null;
        unreadable = unsaved = resetting = false;
        for (Entry entry : ENTRIES.values()) entry.value = entry.initial;
        // Not exists(): with Java 8 on Windows, it is also false for a file that cannot be read.
        if (Files.notExists(file())) save();
        else reload();
    }

    /** Reads the file again if it has changed. Missing or wrong values are ignored, and the file is left alone. */
    static void reload() {
        if (resetting) {
            save();
            return;
        }
        try {
            Path file = file();
            if (Files.notExists(file)) {
                unreadable = false;
                if (unsaved) save();
                return;
            }
            FileTime date = Files.getLastModifiedTime(file);
            if (date.equals(read)) {
                unreadable = false;
                if (unsaved) save();
                return;
            }
            // ISO_8859_1 accepts any byte, so an odd character in a comment is not an error.
            List<String> lines = Files.readAllLines(file, StandardCharsets.ISO_8859_1);
            read = date; // only after a successful read, to try again if the file was locked
            unreadable = unsaved = false;
            for (String line : lines) {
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
            if (contradictory()) {
                Apparition.LOG.warn("[Instant Spawn Points] minPoints is above maxPoints in the config file: maxPoints is used");
            }
        } catch (IOException error) {
            if (!unreadable) Apparition.LOG.error("[Instant Spawn Points] Could not read the config file", error);
            unreadable = true;
        }
    }

    /** Goes back to the default values. */
    static void reset() {
        for (Entry entry : ENTRIES.values()) entry.value = entry.initial;
        resetting = true;
        save();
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
            Apparition.replace(temporary, file);
            read = Files.getLastModifiedTime(file);
            unreadable = unsaved = resetting = false;
        } catch (IOException error) {
            if (!unsaved) Apparition.LOG.error("[Instant Spawn Points] Could not save the config file, trying again later", error);
            unsaved = true;
        }
    }

    static int threads() {
        return THREADS.value == 0 ? DETECTED_THREADS : THREADS.value;
    }

    static int radius() {
        return FIXED_RADIUS != null ? FIXED_RADIUS : CHUNK_RADIUS.value;
    }

    /** The number of points is never above this, even when many players are waiting. */
    static int most() {
        return FIXED_POINTS != null ? FIXED_POINTS : MAX_POINTS.value;
    }

    static int points(int players, int threads) {
        if (FIXED_POINTS != null) return FIXED_POINTS;
        int extra = Math.min(players / PLAYERS_PER_POINT.value, threads / THREADS_PER_POINT.value);
        return Math.min(MAX_POINTS.value, MIN_POINTS.value + extra);
    }
}
