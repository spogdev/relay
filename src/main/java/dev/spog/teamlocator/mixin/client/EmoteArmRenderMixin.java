package dev.spog.teamlocator.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.spog.teamlocator.client.emote.EmoteRenderer;
import dev.spog.teamlocator.client.emote.EmoteState;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Draws the jointed emote arm in place of the vanilla one that {@link EmoteArmMixin} empties.
 *
 * <p><b>Why this hooks the part and not the model.</b> The obvious injection point is
 * {@code Model.renderToBuffer}, and an earlier version used it — at {@code TAIL}, which is wrong in a
 * way that is invisible until you see it in game. {@code renderToBuffer} delegates straight to
 * {@code root().render(...)}, and {@code ModelPart.render} is {@code pushPose → translateAndRotate →
 * draw → children → popPose}. TAIL therefore runs <em>after</em> that {@code popPose}, so the pose
 * stack has already unwound to entity space: every model-space transform, including the root's own
 * offset that lifts the body to standing height, is gone. The arms were drawn detached and low,
 * floating beside the player.
 *
 * <p>Hooking the arm part's own {@code render} instead sidesteps the whole problem. At {@code HEAD}
 * the stack is exactly where vanilla is about to draw that arm — same parent chain, same entity
 * transform, same root offset — so the replacement geometry lands where the real arm would have.
 * Nothing has to be reconstructed by hand, which means nothing can be reconstructed wrongly.
 */
@Mixin(ModelPart.class)
public abstract class EmoteArmRenderMixin {
    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V",
            at = @At("HEAD"))
    private void relay$renderJointedArm(PoseStack matrices, VertexConsumer consumer,
                                        int light, int overlay, int color, CallbackInfo ci) {
        if (!EmoteState.isEmoting() || !EmoteRenderer.shouldRenderArms()) {
            return;
        }
        // Only the two parts registered as the emoting player's arms; every other part in the game
        // also runs through here.
        Boolean right = EmoteRenderer.emoteArmSide((ModelPart) (Object) this);
        if (right == null) {
            return;
        }
        EmoteRenderer.renderArm(matrices, consumer, light, overlay, right);
    }
}
