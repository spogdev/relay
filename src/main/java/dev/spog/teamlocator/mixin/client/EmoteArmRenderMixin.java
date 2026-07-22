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
 * <p>Hooking the arm part's own {@code render} fixes the space, but <em>where</em> in that method
 * matters just as much. {@code HEAD} is still wrong: it runs before the part's own
 * {@code pushPose}/{@code translateAndRotate}, so the stack is at the arm's <em>parent</em> origin
 * and the arm draws out of the body's middle rather than off the shoulder. The injection therefore
 * sits immediately after {@code translateAndRotate}, which is the one point where the stack holds
 * the arm's true position: entity transform, root offset, parent chain and the shoulder pivot, all
 * applied. Nothing is reconstructed by hand, so nothing can be reconstructed wrongly.
 *
 * <p>The baked geometry was verified independently — the upper segment pivots at the origin with its
 * cube spanning y −2..4 and the forearm hinging at y 4, matching vanilla's own arm — so the model
 * was never the problem. Only the space it was drawn in was.
 */
@Mixin(ModelPart.class)
public abstract class EmoteArmRenderMixin {
    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/model/geom/ModelPart;translateAndRotate(Lcom/mojang/blaze3d/vertex/PoseStack;)V",
                    shift = At.Shift.AFTER))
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
