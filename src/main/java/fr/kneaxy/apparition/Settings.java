package fr.kneaxy.apparition;

import java.io.File;
import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.fml.common.Loader;

/** Config file: config/instant-spawn-points.cfg. Changes are used after a few seconds, without a restart. */
final class Settings {
    private static final String GROUP = "points";
    static int minPoints;
    static int maxPoints;
    static int playersPerPoint;
    static int chunkRadius;
    static int latePercent;
    static boolean fixLogin = true;
    static int loginGap = 500;
    static int respawnWait = 15000;
    private static long read = -1;

    private Settings() {}

    static void reload() {
        File file = new File(Loader.instance().getConfigDir(), "instant-spawn-points.cfg");
        if (read != -1 && file.lastModified() == read) return;
        Configuration config = new Configuration(file);
        minPoints = config.getInt("minPoints", GROUP, 2, 1, 20,
            "Spawn points kept ready even when nobody is online, but never more than maxPoints.");
        maxPoints = config.getInt("maxPoints", GROUP, 8, 1, 20, "The number of points never goes above this.");
        playersPerPoint = config.getInt("playersPerPoint", GROUP, 2, 1, 1000, "Players online needed for each extra point.");
        chunkRadius = config.getInt("chunkRadius", GROUP, 0, 0, 16,
            "Terrain prepared around each point, in chunks. 0 = the view distance of the server. Used for new points only.");
        latePercent = config.getInt("lateServerPercent", GROUP, 10, 0, 50,
            "Share of the time used to prepare the center of the points when the server is late, in percent. 0 = wait until it is not late.");
        fixLogin = config.getBoolean("fixLogin", "connection", true,
            "Fixes a Forge bug that sometimes disconnects a player who is joining a busy server.");
        loginGap = config.getInt("loginGap", "connection", 500, 0, 5000,
            "When several players join together, the next one waits until the previous one is in the game, but never longer than this, in milliseconds. 0 = no queue. Raise it if players are still disconnected on a slow server.");
        respawnWait = config.getInt("respawnWait", "respawn", 15000, 0, 60000,
            "When too many players die together, they stay on the death screen until a point is ready, but never longer than this, in milliseconds. 0 = no queue.");
        if (config.hasChanged()) config.save();
        read = file.lastModified();
    }

    static int radius() {
        // One more ring: a chunk is only finished once its neighbors exist.
        int radius = Integer.getInteger("kneaxyapparition.rayon", chunkRadius);
        return radius > 0 ? Math.min(radius, 16) : Math.min(16, Apparition.world.func_73046_m().func_184103_al().func_72395_o() + 1);
    }

    static int points(int players) {
        Integer fixed = Integer.getInteger("kneaxyapparition.points");
        if (fixed != null) return Math.max(0, Math.min(20, fixed));
        return Math.min(maxPoints, minPoints + players / playersPerPoint);
    }
}