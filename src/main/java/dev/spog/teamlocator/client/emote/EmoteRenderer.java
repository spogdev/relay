package dev.spog.teamlocator.client.emote;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.player.PlayerModelType;

/**
 * Owns the jointed arms and poses them from the running emote animation.
 *
 * <p>Client-only: only the local player emotes, and only they can see it.
 */
@Environment(EnvType.CLIENT)
public final class EmoteRenderer {
    /**
     * One arm per side per skin shape. Baking a model allocates and this runs every frame, so the
     * four combinations are built once and reused.
     */
    private static final JointedArm[] arms = new JointedArm[4];

    private EmoteRenderer() {
    }

    /**
     * Whether this render state is the player who is emoting. Only the local player emotes for now,
     * so a teammate rendered in the same frame must not pick up the pose.
     *
     * <p>Matched on the entity id. An earlier attempt compared the {@code skin} instance, on the
     * assumption it was the same cached object the local player resolves to — it is not, so the
     * check was false every frame and the vanilla arms were never hidden. The id is what the render
     * state actually carries for identity, and it is exact.
     */
    public static boolean appliesTo(AvatarRenderState state) {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && state != null && state.id == mc.player.getId();
    }

    /**
     * Draws both jointed arms where the vanilla ones were hidden, posed from the animation.
     *
     * <p>Arms are positioned from the model root, <em>not</em> from the body: composing the shoulder
     * offset on top of the body's transform stacks two translations and parks the arm up by the
     * neck. Pivots are quoted in model units but the pose stack is in block space, so they are
     * divided by 16 — the same conversion {@code ModelPart.translateAndRotate} applies to its own
     * x/y/z.
     */
    /**
     * The vanilla arm parts of the model currently being drawn, recorded each frame by the mixin
     * that empties them, so the render hook can tell an emoting player's arm from any other part.
     *
     * <p>Identity comparison on the part object, not a name lookup: {@code ModelPart} has no back
     * reference to its owner or its key, and every humanoid in the game shares the same part class.
     */
    private static ModelPart rightArmPart;
    private static ModelPart leftArmPart;

    /** Records which parts belong to the emoting player, or clears them when the emote stops. */
    public static void setArmParts(ModelPart right, ModelPart left) {
        rightArmPart = right;
        leftArmPart = left;
    }

    /**
     * Whether this part is one of the emoting player's arms.
     *
     * @return {@code TRUE} for the right arm, {@code FALSE} for the left, {@code null} for anything
     *         else — a boxed Boolean because "not an arm" is a third answer, not a default
     */
    public static Boolean emoteArmSide(ModelPart part) {
        if (part == null) {
            return null;
        }
        if (part == rightArmPart) {
            return Boolean.TRUE;
        }
        if (part == leftArmPart) {
            return Boolean.FALSE;
        }
        return null;
    }

    /**
     * Draws one jointed arm in the pose stack's current space.
     *
     * <p>The caller hooks the vanilla arm part's own render, so the stack is already at that arm's
     * shoulder pivot with the entity and root transforms applied. Nothing is translated here — the
     * segments are drawn exactly where vanilla was about to draw its own arm.
     */
    public static void renderArm(PoseStack matrices, VertexConsumer consumer, int light,
                                 int overlay, boolean right) {
        long elapsed = EmoteState.elapsedMillis();
        // Poses are authored for the shape they want and clamped here, so a pose that would put a
        // forearm inside the chest is opened out just far enough to clear it. See ArmCollision.
        EmoteAnimation.ArmPose pose =
                ArmCollision.resolve(Emotes.DANCE.sample(elapsed, right), right);

        JointedArm arm = armFor(right, slimSkin());
        arm.pose(
                (float) Math.toRadians(pose.shoulderX()),
                (float) Math.toRadians(pose.shoulderY()),
                (float) Math.toRadians(pose.shoulderZ()),
                (float) Math.toRadians(pose.elbow()));
        arm.render(matrices, consumer, light, overlay);
    }

    /** The leg pose at this moment, for the mixin that rotates the vanilla leg parts. */
    public static EmoteAnimation.LegPose legPose(long elapsedMillis, boolean rightLeg) {
        return Emotes.DANCE.sampleLeg(elapsedMillis, rightLeg);
    }

    /** The trunk pose at this moment. */
    public static EmoteAnimation.BodyPose bodyPose(long elapsedMillis) {
        return Emotes.DANCE.sampleBody(elapsedMillis);
    }

    /**
     * Set by the hiding pass when it takes over the local player's arms, and consumed by the render
     * pass.
     *
     * <p>The render hook sits on {@code ModelPart.render}, which knows nothing about whose model it
     * belongs to. Without this handoff the jointed arms were drawn for every player on screen, over
     * the top of their un-hidden vanilla ones. setupAnim always runs immediately before the model
     * renders, so the flag is current by the time it is read.
     */
    private static boolean armsHiddenThisModel;

    /** Records what the hiding pass decided, so the render pass draws only where arms were hidden. */
    public static void setArmsHidden(boolean hidden) {
        armsHiddenThisModel = hidden;
    }

    /** Whether the model about to render is the one whose arms were just hidden. */
    public static boolean shouldRenderArms() {
        return armsHiddenThisModel;
    }

    /** Whether the local player's skin uses the 3px slim arm rather than the 4px classic one. */
    private static boolean slimSkin() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return false;
        }
        return mc.player.getSkin().model() == PlayerModelType.SLIM;
    }

    private static JointedArm armFor(boolean right, boolean slim) {
        int index = (right ? 1 : 0) | (slim ? 2 : 0);
        if (arms[index] == null) {
            arms[index] = JointedArm.create(!right, slim);
        }
        return arms[index];
    }
}
