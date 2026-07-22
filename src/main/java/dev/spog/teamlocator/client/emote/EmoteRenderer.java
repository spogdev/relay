package dev.spog.teamlocator.client.emote;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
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
     * Shoulder pivots from HumanoidModel's mesh: the arms are siblings of the body, both hanging off
     * the model root, with the right arm at {@code offset(-5, 2, 0)} and the left mirrored.
     */
    private static final float SHOULDER_X = 5.0f;
    private static final float SHOULDER_Y = 2.0f;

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
    public static void renderArms(PoseStack matrices, VertexConsumer consumer, int light,
                                  int overlay) {
        long elapsed = EmoteState.elapsedMillis();
        boolean slim = slimSkin();

        // Poses are authored for the shape they want and clamped here, so a pose that would put a
        // forearm inside the chest is opened out just far enough to clear it. See ArmCollision.
        renderArm(matrices, consumer, light, overlay, slim, true,
                ArmCollision.resolve(Emotes.DANCE.sample(elapsed, true), true));
        renderArm(matrices, consumer, light, overlay, slim, false,
                ArmCollision.resolve(Emotes.DANCE.sample(elapsed, false), false));
    }

    /** The leg pose at this moment, for the mixin that rotates the vanilla leg parts. */
    public static EmoteAnimation.LegPose legPose(long elapsedMillis, boolean rightLeg) {
        return Emotes.DANCE.sampleLeg(elapsedMillis, rightLeg);
    }

    /** The trunk pose at this moment. */
    public static EmoteAnimation.BodyPose bodyPose(long elapsedMillis) {
        return Emotes.DANCE.sampleBody(elapsedMillis);
    }

    private static void renderArm(PoseStack matrices, VertexConsumer consumer, int light,
                                  int overlay, boolean slim, boolean right,
                                  EmoteAnimation.ArmPose pose) {
        JointedArm arm = armFor(right, slim);
        arm.pose(
                (float) Math.toRadians(pose.shoulderX()),
                (float) Math.toRadians(pose.shoulderY()),
                (float) Math.toRadians(pose.shoulderZ()),
                (float) Math.toRadians(pose.elbow()));

        // The arms hang off the model root, not off the body part, so the trunk's lean and bob do
        // not reach them automatically — without this they would hover in place while the torso
        // rocked underneath. Applying the body transform first puts the shoulder back where the
        // moving torso actually holds it.
        EmoteAnimation.BodyPose body = bodyPose(EmoteState.elapsedMillis());

        matrices.pushPose();
        matrices.translate(0.0f, body.bobY() / 16.0f, 0.0f);
        matrices.mulPose(Axis.ZP.rotationDegrees(body.leanZ()));
        matrices.mulPose(Axis.YP.rotationDegrees(body.yaw()));
        matrices.mulPose(Axis.XP.rotationDegrees(body.leanX()));
        matrices.translate((right ? -SHOULDER_X : SHOULDER_X) / 16.0f, SHOULDER_Y / 16.0f, 0.0f);
        arm.render(matrices, consumer, light, overlay);
        matrices.popPose();
    }

    /**
     * Set by the hiding pass when it hides the local player's arms, and consumed by the render pass.
     *
     * <p>The render hook sits on {@code Model.renderToBuffer}, which has no render state and so no
     * way to tell whose model it is drawing. Without this handoff the jointed arms were drawn for
     * every player on screen, over the top of their un-hidden vanilla arms. setupAnim always runs
     * immediately before the model renders, so the flag is current by the time it is read.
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
