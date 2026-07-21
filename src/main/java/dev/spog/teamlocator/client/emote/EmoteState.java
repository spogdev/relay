package dev.spog.teamlocator.client.emote;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

/**
 * Whether the local player is currently emoting. Client-only and deliberately trivial for the
 * prototype: one flag, no relay traffic, nobody else can see it.
 *
 * <p>The point of this stage is to answer one question — does a two-segment limb look acceptable
 * with a real skin on it — before any effort goes into choreography or networking. So the pose is a
 * single hardcoded bend rather than an animation.
 */
@Environment(EnvType.CLIENT)
public final class EmoteState {
    /** Elbow bend held while emoting, in degrees. 90 is the clearest test of whether a bend reads. */
    public static final float TEST_ELBOW_DEGREES = 90.0f;
    /** Shoulder pitch while emoting, in degrees; lifts the upper arm so the bend is side-on. */
    public static final float TEST_SHOULDER_DEGREES = -60.0f;

    private static volatile boolean emoting;

    private EmoteState() {
    }

    public static boolean isEmoting() {
        return emoting;
    }

    public static void toggle() {
        emoting = !emoting;
    }

    /** Clears the pose — called on disconnect so it cannot persist into the next world. */
    public static void reset() {
        emoting = false;
    }
}
