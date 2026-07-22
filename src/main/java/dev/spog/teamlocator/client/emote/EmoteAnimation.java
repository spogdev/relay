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
     * <p><b>Signs are not mirrored between arms.</b> These angles go straight to
     * {@code ModelPart.setRotation}, so a given value means the same rotation on both sides — which
     * means the direction that swings an arm <em>outward</em> is opposite per side: roll must be
     * <b>positive for the right arm and negative for the left</b>. Getting this backwards drives
     * both arms through the chest, and reads as a collision bug rather than a data one.
     *
     * @param shoulderX pitch: negative raises the arm forward/up, matching vanilla's xRot
     * @param shoulderY yaw: swings the arm across the body or out to the side
     * @param shoulderZ roll: sideways swing. Positive moves the right arm away from the torso and
     *                  the left arm into it; negative does the reverse.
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

    /**
     * One leg's angles, in degrees.
     *
     * <p>A leg is a single cuboid with one pivot at the hip, so unlike an arm there is no knee to
     * bend. The reference's bent-knee bounce therefore has to be implied by hip swing and by the
     * body dropping, not by folding the leg.
     *
     * @param hipX  pitch: negative swings the leg forward
     * @param hipZ  roll: swings the leg out to the side
     */
    public record LegPose(float hipX, float hipZ) {
        /** Standing straight, which is where a leg sits when a frame does not mention it. */
        public static final LegPose REST = new LegPose(0.0f, 0.0f);

        LegPose lerp(LegPose to, float t) {
            return new LegPose(hipX + (to.hipX - hipX) * t, hipZ + (to.hipZ - hipZ) * t);
        }
    }

    /**
     * The trunk: how the whole model leans, and how far it drops.
     *
     * <p>{@code bobY} is what sells the bounce. The reference's dancers are constantly rising and
     * settling on bent knees, and since the model has no knee joint, moving the body down the y axis
     * is the only honest way to reproduce that — it reads as a weight shift rather than a glitch
     * because the legs swing with it.
     *
     * @param leanX  torso pitch in degrees; negative leans forward
     * @param leanZ  torso roll in degrees; the side-to-side rock
     * @param yaw    torso twist in degrees
     * @param bobY   vertical offset in model units; positive sinks the body
     */
    public record BodyPose(float leanX, float leanZ, float yaw, float bobY) {
        /** Upright and unshifted. */
        public static final BodyPose REST = new BodyPose(0.0f, 0.0f, 0.0f, 0.0f);

        BodyPose lerp(BodyPose to, float t) {
            return new BodyPose(
                    leanX + (to.leanX - leanX) * t,
                    leanZ + (to.leanZ - leanZ) * t,
                    yaw + (to.yaw - yaw) * t,
                    bobY + (to.bobY - bobY) * t);
        }
    }

    /** Everything the rig can pose at one moment. {@code atMillis} is from the loop's start. */
    public record Keyframe(long atMillis, ArmPose right, ArmPose left,
                           LegPose rightLeg, LegPose leftLeg, BodyPose body) {
        /** Arms-only frame, for poses where the lower body just holds its neutral stance. */
        public Keyframe(long atMillis, ArmPose right, ArmPose left) {
            this(atMillis, right, left, LegPose.REST, LegPose.REST, BodyPose.REST);
        }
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
        Span s = spanAt(elapsedMillis);
        return (rightArm ? s.from().right() : s.from().left())
                .lerp(rightArm ? s.to().right() : s.to().left(), s.t());
    }

    /** The leg pose at this moment. */
    public LegPose sampleLeg(long elapsedMillis, boolean rightLeg) {
        Span s = spanAt(elapsedMillis);
        return (rightLeg ? s.from().rightLeg() : s.from().leftLeg())
                .lerp(rightLeg ? s.to().rightLeg() : s.to().leftLeg(), s.t());
    }

    /** The trunk pose at this moment. */
    public BodyPose sampleBody(long elapsedMillis) {
        Span s = spanAt(elapsedMillis);
        return s.from().body().lerp(s.to().body(), s.t());
    }

    /** A pair of adjacent keyframes and the eased blend factor between them. */
    private record Span(Keyframe from, Keyframe to, float t) {
    }

    /**
     * Locates the keyframe pair surrounding this moment, with easing already applied.
     *
     * <p>Shared by every channel so arms, legs and body are always read from the same instant — if
     * each sampled independently they could disagree by a frame and the pose would come apart.
     */
    private Span spanAt(long elapsedMillis) {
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
                return new Span(from, to, ease(progress));
            }
        }
        Keyframe last = frames.get(frames.size() - 1);
        return new Span(last, last, 0.0f);
    }

    /** Smoothstep: slow at both ends, quick through the middle. */
    private static float ease(float t) {
        float c = Math.max(0.0f, Math.min(1.0f, t));
        return c * c * (3.0f - 2.0f * c);
    }
}
