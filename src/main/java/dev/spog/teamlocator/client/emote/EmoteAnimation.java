package dev.spog.teamlocator.client.emote;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

import java.util.List;

/**
 * A looping arm animation: a list of poses, each held at a time offset, interpolated between.
 *
 * <p>Deliberately small. Only the two joints the model actually has are animated — shoulder
 * (3 axes) and elbow (pitch only, since a real elbow is a hinge) — because anything else would
 * describe motion the rig cannot perform.
 */
@Environment(EnvType.CLIENT)
public final class EmoteAnimation {
    /**
     * One arm's joint angles, in degrees.
     *
     * @param shoulderX pitch: negative raises the arm forward/up, matching vanilla's xRot
     * @param shoulderY yaw: swings the arm across the body or out to the side
     * @param shoulderZ roll: lifts the arm sideways away from the torso
     * @param elbow     hinge bend; positive folds the forearm up toward the shoulder
     */
    public record ArmPose(float shoulderX, float shoulderY, float shoulderZ, float elbow) {
        /** Linear blend toward {@code to}. Angles are in degrees, so this is a plain lerp. */
        ArmPose lerp(ArmPose to, float t) {
            return new ArmPose(
                    shoulderX + (to.shoulderX - shoulderX) * t,
                    shoulderY + (to.shoulderY - shoulderY) * t,
                    shoulderZ + (to.shoulderZ - shoulderZ) * t,
                    elbow + (to.elbow - elbow) * t);
        }
    }

    /** Both arms at a moment in time. {@code atMillis} is measured from the loop's start. */
    public record Keyframe(long atMillis, ArmPose right, ArmPose left) {
    }

    private final List<Keyframe> frames;
    private final long durationMillis;

    /**
     * @param frames   keyframes in ascending time order; the last one's time is the loop length,
     *                 and the loop blends from it back to the first
     */
    public EmoteAnimation(List<Keyframe> frames) {
        if (frames.size() < 2) {
            throw new IllegalArgumentException("an animation needs at least two keyframes");
        }
        this.frames = List.copyOf(frames);
        this.durationMillis = frames.get(frames.size() - 1).atMillis();
    }

    public long durationMillis() {
        return durationMillis;
    }

    /**
     * The pose at {@code elapsedMillis} into the loop, wrapping past the end.
     *
     * @param rightArm whether to return the right arm's pose rather than the left's
     */
    public ArmPose sample(long elapsedMillis, boolean rightArm) {
        long t = Math.floorMod(elapsedMillis, Math.max(1L, durationMillis));

        // Find the pair of keyframes t falls between. Linear scan: these lists are a handful of
        // entries, so an index would cost more in complexity than it saves in time.
        for (int i = 0; i < frames.size() - 1; i++) {
            Keyframe from = frames.get(i);
            Keyframe to = frames.get(i + 1);
            if (t >= from.atMillis() && t <= to.atMillis()) {
                long span = to.atMillis() - from.atMillis();
                float progress = span <= 0 ? 0.0f : (t - from.atMillis()) / (float) span;
                // Ease in and out of every pose. The routine this imitates hits sharp held shapes
                // rather than gliding between them, and a linear blend reads as floating.
                float eased = ease(progress);
                return (rightArm ? from.right() : from.left())
                        .lerp(rightArm ? to.right() : to.left(), eased);
            }
        }
        Keyframe last = frames.get(frames.size() - 1);
        return rightArm ? last.right() : last.left();
    }

    /** Smoothstep: slow at both ends, quick through the middle. */
    private static float ease(float t) {
        float c = Math.max(0.0f, Math.min(1.0f, t));
        return c * c * (3.0f - 2.0f * c);
    }
}
