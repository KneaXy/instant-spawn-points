package fr.kneaxy.apparition;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.play.client.CPacketClientStatus;
import net.minecraft.network.play.client.CPacketClientStatus$State;
import net.minecraft.util.math.BlockPos;

/**
 * When many players die together, there are not enough prepared points for everybody. Instead of sending them all to places
 * that do not exist yet, each one stays on the death screen until a point is ready. The first who asked is the first served.
 */
public final class Respawn {
    private static final class Waiting {
        final NetHandlerPlayServer handler;
        final EntityPlayerMP player;
        final long since = System.nanoTime();

        Waiting(NetHandlerPlayServer handler) {
            this.handler = handler;
            this.player = handler.field_147369_b;
        }
    }

    /** Players waiting for their turn. Server thread only. */
    static final List<Waiting> line = new ArrayList<>();
    private static boolean serving;

    private Respawn() {}

    /**
     * Called when a player clicks the respawn button.
     *
     * @return true to keep the player waiting. The request is then done again later, by this class.
     */
    public static boolean hold(NetHandlerPlayServer handler, CPacketClientStatus packet) {
        if (serving || packet.func_149435_c() != CPacketClientStatus$State.PERFORM_RESPAWN || !useful()) return false;
        EntityPlayerMP player = handler.field_147369_b;
        // Coming back from the End uses the same request, but the player is not dead.
        if (player == null || player.field_71136_j || player.func_110143_aJ() > 0) return false;
        // Clicking again does not change the place in the line.
        for (Waiting waiting : line) if (waiting.handler == handler && waiting.player == player) return true;
        if (elsewhere(player) || line.isEmpty() && Apparition.good()) return false;
        line.add(new Waiting(handler));
        return true;
    }

    /** False when waiting would not give a prepared point. */
    private static boolean useful() {
        return Apparition.world != null && Apparition.ON && Settings.respawnWait > 0 && !Apparition.noPlace
            && !Apparition.world.func_72912_H().func_76093_s() && Apparition.target() != 0;
    }

    /** Players with a bed, or who respawn in another dimension, do not need a random point. */
    private static boolean elsewhere(EntityPlayerMP player) {
        if (player.field_70170_p != Apparition.world && player.field_70170_p.field_73011_w.func_76567_e()) return true;
        try {
            return (BlockPos) EntityPlayer.class.getMethod("getBedLocation", int.class).invoke(player, 0) != null;
        } catch (ReflectiveOperationException error) {
            return player.func_180470_cg() != null;
        }
    }

    /** Every tick: lets the first players respawn while there are points for them, or when they waited too long. */
    static void serve() {
        while (!line.isEmpty()) {
            Waiting first = line.get(0);
            boolean gone = !first.handler.field_147371_a.func_150724_d() || first.handler.field_147369_b != first.player
                || first.player.func_110143_aJ() > 0;
            if (!gone && useful() && !Apparition.good()
                && System.nanoTime() - first.since < Settings.respawnWait * 1_000_000L) return;
            line.remove(0);
            if (gone) continue;
            serving = true;
            try {
                first.handler.func_147342_a(new CPacketClientStatus(CPacketClientStatus$State.PERFORM_RESPAWN));
            } catch (RuntimeException error) {
                // Same as the game when a request fails: only this one is lost, and the player can click again.
                Apparition.LOG.error("Could not respawn a player", error);
            } finally {
                serving = false;
            }
        }
    }
}