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
     * <p>Matched on the skin instance rather than a name: the render state carries no identity
     * beyond its nameTag (which is absent in first person and spoofable anyway), while the skin is
     * the same cached object the local player resolves to. Two players sharing a skin would both
     * pose — acceptable for a local-only prototype, and moot once emotes carry a real UUID over the
     * relay.
     */
    public static boolean appliesTo(AvatarRenderState state) {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && state != null
                && state.skin != null
                && state.skin == mc.player.getSkin();
    }

    /**
     * Draws the emoting arm where the vanilla one was hidden.
     *
     * @param body the model's body part, used to inherit the shoulder's position in the stack
     */
    public static void renderArm(PoseStack matrices, VertexConsumer consumer, int light, int overlay,
                                 ModelPart body) {
        JointedArm arm = armFor(slimSkin());
        arm.pose(
                (float) Math.toRadians(EmoteState.TEST_SHOULDER_DEGREES), 0.0f, 0.0f,
                (float) Math.toRadians(EmoteState.TEST_ELBOW_DEGREES));

        matrices.pushPose();
        // Follow the body's transform so the arm tracks the torso, then step out to the shoulder.
        // Vanilla places the right arm's pivot at x=-5, y=2 relative to the body's origin.
        body.translateAndRotate(matrices);
        matrices.translate(-5.0f / 16.0f, 2.0f / 16.0f, 0.0f);
        arm.render(matrices, consumer, light, overlay);
        matrices.popPose();
    }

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
