package dev.spog.teamlocator.client.emote;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

/**
 * Whether the local player is emoting, and how far into the loop they are.
 *
 * <p>Client-only: nothing here is sent anywhere, so nobody else sees the emote yet.
 *
 * <p>Time is tracked as a wall-clock start stamp rather than a tick counter so the animation runs at
 * a real-world rate regardless of frame rate, and so the renderer can sample it without needing a
 * tick hook of its own.
 */
@Environment(EnvType.CLIENT)
public final class EmoteState {
    private static volatile boolean emoting;
    private static volatile long startedAtMillis;

    private EmoteState() {
    }

    public static boolean isEmoting() {
        return emoting;
    }

    public static void toggle() {
        emoting = !emoting;
        if (emoting) {
            // Restart from the top so the loop always begins at its neutral opening pose rather
            // than wherever the previous run happened to stop.
            startedAtMillis = System.currentTimeMillis();
        }
    }

    /** Milliseconds since the emote started; 0 when not emoting. */
    public static long elapsedMillis() {
        return emoting ? System.currentTimeMillis() - startedAtMillis : 0L;
    }

    /** Clears the pose — called on connect and disconnect so it cannot persist into a new world. */
    public static void reset() {
        emoting = false;
    }
}
