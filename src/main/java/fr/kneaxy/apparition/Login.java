package fr.kneaxy.apparition;

import io.netty.channel.Channel;
import java.lang.ref.WeakReference;
import java.util.concurrent.RejectedExecutionException;
import net.minecraft.network.EnumConnectionState;
import net.minecraft.network.NetworkManager;

/**
 * Forge for 1.12.2 switches a new connection to the game protocol from the server thread, while its last login messages
 * may still wait in the network thread. When the processor is busy, they leave too late and the player is disconnected with
 * "Can't serialize unregistered packet". This happens without this mod too, but preparing terrain makes it more frequent.
 *
 * Forge also mixes up players who finish joining at the very same instant, so they are let in one after another.
 */
public final class Login {
    /** The last player let in, until they are in the game. Server thread only. */
    private static WeakReference<NetworkManager> last;
    private static long since;

    private Login() {}

    /**
     * Called when a player is ready to join, then again every tick until this returns true. The next player waits until the
     * previous one is in the game or gone, but never longer than the setting.
     */
    public static boolean turn(NetworkManager manager) {
        if (Apparition.world == null || Settings.loginGap <= 0) return true;
        NetworkManager previous = last == null ? null : last.get();
        long now = System.nanoTime();
        if (previous != null && previous != manager && previous.func_150724_d()
            && now - since < Settings.loginGap * 1_000_000L) return false;
        last = new WeakReference<>(manager);
        since = now;
        return true;
    }

    /** This player is in the game: the next one can come. */
    static void joined(NetworkManager manager) {
        if (last != null && last.get() == manager) last = null;
    }

    /**
     * Replaces the switch. The network thread does it, after the messages that are already waiting. The server thread must
     * not wait for this: it holds a lock that the network thread needs when somebody else connects at the same moment.
     */
    public static void play(NetworkManager manager, EnumConnectionState state, Channel channel) {
        // Finding a spawn point may have taken a while: the exchange with the player only starts now.
        if (last != null && last.get() == manager) since = System.nanoTime();
        if (Settings.fixLogin && channel != null && !channel.eventLoop().inEventLoop()) {
            try {
                channel.eventLoop().execute(() -> manager.func_150723_a(state));
                return;
            } catch (RejectedExecutionException error) {
                // The server is stopping: do it like Forge.
            }
        }
        manager.func_150723_a(state);
    }
}