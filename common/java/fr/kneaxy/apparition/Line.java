package fr.kneaxy.apparition;

import fr.kneaxy.apparition.mixin.ConfigurationAccess;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.storage.LevelResource;

/**
 * When many players join or die together, there are not enough prepared points for everybody. The vanilla search would
 * then freeze the server for each of them. Instead, each one waits until a point is ready: on the loading screen for a
 * new player, on the death screen for a dead one. First come, first served. Server thread only.
 */
public final class Line {
    /** With a smaller spawn radius, the vanilla search is fast and there is no room for many points. */
    private static final int SMALLEST_RADIUS = 128;

    private static final class Waiting {
        /** The connection of a player who is joining, or null. */
        ServerConfigurationPacketListenerImpl joining;
        /** The connection of a dead player, or null. */
        ServerGamePacketListenerImpl game;
        ServerPlayer dead;
        final long since = System.nanoTime();

        boolean gone() {
            if (joining != null) return !joining.isAcceptingMessages();
            return !game.isAcceptingMessages() || game.player != dead || dead.getHealth() > 0;
        }

        UUID id() {
            return joining != null ? joining.getOwner().getId() : dead.getUUID();
        }
    }

    private static final List<Waiting> line = new ArrayList<>();
    /** A request that already waited is being done again. */
    private static boolean serving;

    private Line() {}

    static void clear() {
        line.clear();
        serving = false;
    }

    static boolean isEmpty() {
        return line.isEmpty();
    }

    static int size() {
        return line.size();
    }

    /** False when waiting would not give a prepared point. */
    private static boolean useful() {
        return Apparition.ON && Apparition.world != null && Settings.QUEUE_WAIT.value > 0 && Settings.most() > 0
            && !Apparition.noPlace && Apparition.normal(Apparition.world) && Apparition.spawnRadius() >= SMALLEST_RADIUS;
    }

    /** True for a player who already came here: the game puts them back where they were. */
    static boolean saved(UUID id) {
        return Files.exists(Apparition.world.getServer().getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(id + ".dat"));
    }

    private static Apparition.Spot best() {
        Apparition.Spot best = null;
        for (Apparition.Spot spot : Apparition.spots) {
            if (Apparition.good(spot) && (best == null || spot.ready && !best.ready)) best = spot;
        }
        return best;
    }

    /** Keeps a good point for this player, if there is one. */
    private static boolean reserve(UUID id) {
        Apparition.Spot spot = best();
        if (spot == null) return false;
        spot.owner = id;
        spot.until = System.nanoTime() + 30_000_000_000L;
        return true;
    }

    /**
     * Called when a player is ready to leave the loading screen.
     *
     * @return true to keep the player waiting. This class lets them in later.
     */
    public static boolean hold(ServerConfigurationPacketListenerImpl joining) {
        if (serving || Apparition.world == null || !Apparition.world.getServer().isSameThread() || !useful()) return false;
        for (Waiting waiting : line) if (waiting.joining == joining) return true;
        UUID id = joining.getOwner().getId();
        if (saved(id) || line.isEmpty() && reserve(id)) return false;
        Waiting waiting = new Waiting();
        waiting.joining = joining;
        line.add(waiting);
        return true;
    }

    /**
     * Called when a player clicks the respawn button.
     *
     * @return true to keep the player waiting. This class does the same request again later.
     */
    public static boolean hold(ServerGamePacketListenerImpl game, ServerboundClientCommandPacket packet) {
        if (serving || packet.getAction() != ServerboundClientCommandPacket.Action.PERFORM_RESPAWN || !useful()) return false;
        ServerPlayer player = game.player;
        // Coming back from the End uses the same request, but the player is not dead.
        if (player == null || player.wonGame || player.getHealth() > 0) return false;
        // Clicking again does not change the place in the line.
        for (Waiting waiting : line) if (waiting.game == game && waiting.dead == player) return true;
        // Players with a bed or a respawn anchor do not need a random point.
        if (player.getRespawnPosition() != null || line.isEmpty() && reserve(player.getUUID())) return false;
        Waiting waiting = new Waiting();
        waiting.game = game;
        waiting.dead = player;
        line.add(waiting);
        return true;
    }

    /** Every tick: lets the first players in while there are points for them, or when they waited too long. */
    static void serve() {
        while (!line.isEmpty()) {
            Waiting first = line.get(0);
            boolean late = false;
            if (!first.gone()) {
                boolean kept = reserve(first.id());
                late = !kept && System.nanoTime() - first.since >= Settings.QUEUE_WAIT.value * 1_000_000_000L;
                if (!kept && !late && useful()) return;
            }
            line.remove(0);
            if (first.gone()) continue;
            serving = true;
            try {
                if (first.joining != null) ((ConfigurationAccess) first.joining).kneaxy$next();
                else first.game.handleClientCommand(new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
            } catch (RuntimeException error) {
                // Only this request is lost: a dead player can click again.
                Apparition.LOG.error("[Instant Spawn Points] Could not let a waiting player in", error);
            } finally {
                serving = false;
            }
            // The vanilla search can be long: only one per tick.
            if (late) return;
        }
    }
}