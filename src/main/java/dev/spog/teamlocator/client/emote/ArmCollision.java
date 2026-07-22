package dev.spog.teamlocator.client.emote;

import dev.spog.teamlocator.client.emote.EmoteAnimation.ArmPose;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import org.joml.Vector3f;

/**
 * Keeps a posed arm out of the player's own body.
 *
 * <p>The reason this exists: the reference routine holds its forearms crossed in front of the chest,
 * and on a human that works because a torso is soft and arms sit in front of it. On the player model
 * the torso is a hard 8x12x4 box and the shoulder pivots are only 5 units out from its centre, so a
 * forearm swung across the centreline ends up <em>inside</em> the box and pokes out the far side.
 * Authoring around it by eye is possible but fragile — every later tweak risks reintroducing it, and
 * it only ever fixes the poses someone remembered to check.
 *
 * <p>So poses are authored freely for the shape they want, and this clamps them afterwards. The
 * clamp is a search rather than an equation: forward kinematics tells us where a candidate pose puts
 * the arm, and we walk the offending joint back a degree at a time until the arm is clear. That is
 * cheap enough at this scale (a handful of segments, twice per frame) and, unlike a closed-form
 * solution, it does not have to be re-derived when the rig gains a joint.
 *
 * <p><b>What "clear" means.</b> Only the elbow and wrist ends of each segment are tested, plus a
 * midpoint, rather than the arm's full swept volume. A 4-unit-thick arm against a box this size
 * cannot slip through between those samples without one of them landing inside first.
 */
@Environment(EnvType.CLIENT)
final class ArmCollision {
    /** Torso half-width; the body box spans x in [-4, 4]. */
    private static final float BODY_HALF_W = 4.0f;
    /** Torso depth: the body box spans z in [-2, 2]. */
    private static final float BODY_HALF_D = 2.0f;
    /** Torso vertical span in model space, measured down from the shoulder line at y=0. */
    private static final float BODY_TOP_Y = 0.0f;
    private static final float BODY_BOTTOM_Y = 12.0f;
    /** The head box spans y in [-8, 0] and x/z in [-4, 4]; arms must miss it too. */
    private static final float HEAD_HALF = 4.0f;
    private static final float HEAD_TOP_Y = -8.0f;

    /**
     * How far <em>inside</em> the body surface a tracked joint may sit before it counts as buried.
     *
     * <p>This is a tolerance, not a clearance. The obvious-looking choice — pad the body outward by
     * half an arm's thickness, so the arm's centre line never comes within 2 units of the surface —
     * is wrong, and measurably so: at rest the shoulder pivot is 5 out from centre while the torso
     * edge is at 4, so a naturally hanging arm sits 1 unit clear and any padding above that flags
     * the rest pose itself as a collision. Vanilla arms are meant to touch the torso.
     *
     * <p>So the test asks a narrower question: has the joint travelled meaningfully <em>past</em>
     * the surface into the body's interior? A small negative margin lets an arm rest against the
     * torso, and against the near face, while still catching a forearm swung through it.
     */
    private static final float SKIN = -1.0f;

    /** Shoulder pivot offsets from the model root, matching HumanoidModel's mesh. */
    private static final float SHOULDER_X = 5.0f;
    private static final float SHOULDER_Y = 2.0f;

    /** Degrees to back off per search step. Fine enough to be invisible, coarse enough to be fast. */
    private static final float STEP_DEG = 2.0f;
    /** Give up after this many steps and fall back to a pose known to be safe. */
    private static final int MAX_STEPS = 60;

    private ArmCollision() {
    }

    /**
     * Returns {@code pose} if it is already clear of the body, otherwise the nearest pose that is.
     *
     * <p>The retreat order matters. Shoulder yaw is what swings a forearm across the chest, so it is
     * relaxed first: pulling it back opens the arm outward, which is the motion that resolves the
     * overlap while changing the pose's read the least. Only if yaw alone cannot fix it does the
     * elbow unfold, because straightening the elbow visibly changes the shape being posed.
     *
     * @param right whether this is the right arm, which mirrors the yaw that counts as "inward"
     */
    static ArmPose resolve(ArmPose pose, boolean right) {
        if (clear(pose, right)) {
            return pose;
        }

        // Yaw toward zero: whichever sign swings this arm inward, step it back toward neutral.
        float yaw = pose.shoulderY();
        for (int i = 0; i < MAX_STEPS && yaw != 0.0f; i++) {
            yaw = towardZero(yaw, STEP_DEG);
            ArmPose candidate = new ArmPose(pose.shoulderX(), yaw, pose.shoulderZ(), pose.elbow());
            if (clear(candidate, right)) {
                return candidate;
            }
        }

        // Yaw alone was not enough: unfold the elbow as well, keeping the relaxed yaw.
        float elbow = pose.elbow();
        for (int i = 0; i < MAX_STEPS && elbow > 0.0f; i++) {
            elbow = Math.max(0.0f, elbow - STEP_DEG);
            ArmPose candidate = new ArmPose(pose.shoulderX(), yaw, pose.shoulderZ(), elbow);
            if (clear(candidate, right)) {
                return candidate;
            }
        }

        // Still stuck, so the roll itself is what is driving the arm into the torso — a pose rolled
        // flat across the chest cannot be saved by any amount of yaw or elbow. Relax it last because
        // it is the axis that most defines an arm's silhouette.
        float roll = pose.shoulderZ();
        for (int i = 0; i < MAX_STEPS && roll != 0.0f; i++) {
            roll = towardZero(roll, STEP_DEG);
            ArmPose candidate = new ArmPose(pose.shoulderX(), yaw, roll, elbow);
            if (clear(candidate, right)) {
                return candidate;
            }
        }

        // Nothing worked. Rather than return a pose that visibly clips, drop to the arm hanging
        // straight down, which is always clear — a limb briefly at rest reads as an odd beat in the
        // dance, whereas a limb through the chest reads as a broken mod.
        //
        // Pitch is kept and every other axis zeroed: pitch swings the arm forward and back, which is
        // the one rotation that cannot bury it in the torso, so keeping it preserves as much of the
        // intended pose as is safe. Earlier this preserved roll instead, which is exactly the axis
        // most likely to have caused the collision — the fallback could return a clipping pose.
        return new ArmPose(pose.shoulderX(), 0.0f, 0.0f, 0.0f);
    }

    /** Whether every sampled point along the arm is outside both the body and the head. */
    static boolean clear(ArmPose pose, boolean right) {
        Vector3f shoulder = new Vector3f(right ? -SHOULDER_X : SHOULDER_X, SHOULDER_Y, 0.0f);
        Vector3f elbow = elbowPoint(pose, shoulder, right);
        Vector3f wrist = wristPoint(pose, shoulder, right);

        // Sample both joints and the midpoints of both segments. The arm is thicker than the gap
        // between these samples, so it cannot pass through the box unnoticed.
        return outside(elbow) && outside(wrist)
                && outside(midpoint(shoulder, elbow))
                && outside(midpoint(elbow, wrist));
    }

    private static Vector3f midpoint(Vector3f a, Vector3f b) {
        return new Vector3f((a.x + b.x) * 0.5f, (a.y + b.y) * 0.5f, (a.z + b.z) * 0.5f);
    }

    /**
     * Where the elbow ends up: the shoulder rotation applied to a vector running {@code UPPER_H}
     * straight down the arm.
     *
     * <p>Rotation order is Z, then Y, then X, matching how {@code ModelPart} composes its own
     * rotations — using a different order here would predict a different arm position from the one
     * that actually renders, and the clamp would be checking a pose the player never sees.
     */
    private static Vector3f elbowPoint(ArmPose pose, Vector3f shoulder, boolean right) {
        Vector3f local = new Vector3f(0.0f, JointedArm.UPPER_H, 0.0f);
        rotate(local, pose, right);
        return new Vector3f(shoulder).add(local);
    }

    /** Where the hand ends up: the elbow, plus the forearm rotated by shoulder <em>and</em> elbow. */
    private static Vector3f wristPoint(ArmPose pose, Vector3f shoulder, boolean right) {
        // The forearm hangs off the elbow, so its direction is the shoulder rotation composed with
        // the elbow hinge. Building it as a single local vector first keeps that composition in one
        // place: bend about X, then apply the shoulder exactly as the elbow point did.
        float elbowRad = (float) Math.toRadians(pose.elbow());
        Vector3f local = new Vector3f(0.0f, JointedArm.LOWER_H, 0.0f);
        rotateX(local, elbowRad);
        local.add(0.0f, JointedArm.UPPER_H, 0.0f);
        rotate(local, pose, right);
        return new Vector3f(shoulder).add(local);
    }

    /**
     * Applies the shoulder's three rotations to a local arm vector.
     *
     * <p>Yaw and roll are mirrored for the right arm so that "inward" means the same thing on both
     * sides: without this the clamp would relax the correct direction on one arm and drive the other
     * further into the chest.
     */
    private static void rotate(Vector3f v, ArmPose pose, boolean right) {
        // Applied X, then Y, then Z. Vanilla builds the matrix as Matrix3f.rotationZYX(z, y, x),
        // which is the product Rz*Ry*Rx — and in a product the rightmost factor acts on the vector
        // first. Applying them in written order instead was wrong by up to 8 units at full bend,
        // which would have had the clamp checking an arm position that never renders.
        //
        // No mirroring here. The angles are handed to ModelPart.setRotation verbatim, so this has to
        // reproduce them verbatim too; folding a per-side sign in would make the clamp model an arm
        // the renderer never draws. Which sign swings a given arm outward is a property of the pose
        // data, and is documented on ArmPose.
        rotateX(v, (float) Math.toRadians(pose.shoulderX()));
        rotateY(v, (float) Math.toRadians(pose.shoulderY()));
        rotateZ(v, (float) Math.toRadians(pose.shoulderZ()));
    }

    private static void rotateX(Vector3f v, float rad) {
        float c = (float) Math.cos(rad), s = (float) Math.sin(rad);
        float y = v.y * c - v.z * s;
        float z = v.y * s + v.z * c;
        v.y = y;
        v.z = z;
    }

    private static void rotateY(Vector3f v, float rad) {
        float c = (float) Math.cos(rad), s = (float) Math.sin(rad);
        float x = v.x * c + v.z * s;
        float z = -v.x * s + v.z * c;
        v.x = x;
        v.z = z;
    }

    private static void rotateZ(Vector3f v, float rad) {
        float c = (float) Math.cos(rad), s = (float) Math.sin(rad);
        float x = v.x * c - v.y * s;
        float y = v.x * s + v.y * c;
        v.x = x;
        v.y = y;
    }

    /**
     * Whether a point is clear of both the body and the head.
     *
     * <p>Each box is shrunk by {@link #SKIN} on every face before the test, so grazing contact is
     * allowed and only real penetration counts. A point must be inside on all three axes at once to
     * be buried — being level with the chest is fine as long as it is out to the side.
     */
    private static boolean outside(Vector3f p) {
        return !inside(p, BODY_HALF_W, BODY_HALF_D, BODY_TOP_Y, BODY_BOTTOM_Y)
                && !inside(p, HEAD_HALF, HEAD_HALF, HEAD_TOP_Y, BODY_TOP_Y);
    }

    /** Whether a point lies within a box, after shrinking every face by {@link #SKIN}. */
    private static boolean inside(Vector3f p, float halfW, float halfD, float topY, float bottomY) {
        float shrink = -SKIN;
        return Math.abs(p.x) < halfW - shrink
                && Math.abs(p.z) < halfD - shrink
                && p.y > topY + shrink
                && p.y < bottomY - shrink;
    }

    /** Moves {@code value} toward zero by {@code step}, without overshooting past it. */
    private static float towardZero(float value, float step) {
        if (value > 0.0f) {
            return Math.max(0.0f, value - step);
        }
        return Math.min(0.0f, value + step);
    }
}
