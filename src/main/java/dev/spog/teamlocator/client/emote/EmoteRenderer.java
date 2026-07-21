package dev.spog.teamlocator.client.emote;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.player.PlayerModelType;

/**
 * Owns the jointed arms and poses them for the current emote.
 *
 * <p>Client-only prototype: only the local player emotes, and only they can see it. The arms are
 * built lazily and cached per skin shape, because baking a model allocates and this runs per frame.
 */
@Environment(EnvType.CLIENT)
public final class EmoteRenderer {
    /** One arm per skin shape; a player's shape rarely changes, so two instances cover every case. */
    private static JointedArm slimArm;
    private static JointedArm wideArm;

    private EmoteRenderer() {
    }

    /**
     * Whether this render state is the player who is emoting. The prototype is local-only, so a
     * teammate rendered in the same frame must not pick up the pose.
     *
     * <p>Matched on the entity id. An earlier attempt compared the {@code skin} instance, on the
     * assumption it was the same cached object the local player resolves to — it is not, so the
     * check was false every frame and the vanilla arm was never hidden. The id is what the render
     * state actually carries for identity, and it is exact.
     */
    public static boolean appliesTo(AvatarRenderState state) {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && state != null && state.id == mc.player.getId();
    }

    /**
     * Draws the emoting arm where the vanilla one was hidden.
     *
     * <p>The arm is positioned from the model root, <em>not</em> from the body. In HumanoidModel the
     * arms are siblings of the body — both hang off the root, and the right arm's rest pose is
     * {@code offset(-5, 2, 0)} in that space. Composing the shoulder offset on top of the body's
     * transform instead (as this first did) stacks two translations and parks the arm up by the
     * neck.
     *
     * <p>Pivots are quoted in model units but the pose stack is in block space, so they are divided
     * by 16 — the same conversion {@code ModelPart.translateAndRotate} applies to its own x/y/z.
     */
    public static void renderArm(PoseStack matrices, VertexConsumer consumer, int light,
                                 int overlay) {
        JointedArm arm = armFor(slimSkin());
        arm.pose(
                (float) Math.toRadians(EmoteState.TEST_SHOULDER_DEGREES), 0.0f, 0.0f,
                (float) Math.toRadians(EmoteState.TEST_ELBOW_DEGREES));

        matrices.pushPose();
        matrices.translate(RIGHT_SHOULDER_X / 16.0f, RIGHT_SHOULDER_Y / 16.0f, 0.0f);
        arm.render(matrices, consumer, light, overlay);
        matrices.popPose();
    }

    /**
     * Set by the hiding pass when it hides the local player's arm, and consumed by the render pass.
     *
     * <p>The render hook sits on {@code Model.renderToBuffer}, which has no render state and so no
     * way to tell whose model it is drawing. Without this handoff the jointed arm was drawn for
     * every player on screen, over the top of their un-hidden vanilla arm. setupAnim always runs
     * immediately before the model renders, so the flag is current by the time it is read.
     */
    private static boolean armHiddenThisModel;

    /** Records what the hiding pass decided, so the render pass draws only where an arm was hidden. */
    public static void setArmHidden(boolean hidden) {
        armHiddenThisModel = hidden;
    }

    /** Whether the model about to render is the one whose arm was just hidden. */
    public static boolean shouldRenderArm() {
        return armHiddenThisModel;
    }

    /** Right arm's rest pivot, from HumanoidModel's mesh: offset(-5, 2, 0) relative to the root. */
    private static final float RIGHT_SHOULDER_X = -5.0f;
    private static final float RIGHT_SHOULDER_Y = 2.0f;

    /** Whether the local player's skin uses the 3px slim arm rather than the 4px classic one. */
    private static boolean slimSkin() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return false;
        }
        return mc.player.getSkin().model() == PlayerModelType.SLIM;
    }

    private static JointedArm armFor(boolean slim) {
        if (slim) {
            if (slimArm == null) {
                slimArm = JointedArm.create(false, true);
            }
            return slimArm;
        }
        if (wideArm == null) {
            wideArm = JointedArm.create(false, false);
        }
        return wideArm;
    }
}
