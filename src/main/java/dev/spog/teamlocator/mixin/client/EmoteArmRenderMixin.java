package dev.spog.teamlocator.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.spog.teamlocator.client.emote.EmoteRenderer;
import dev.spog.teamlocator.client.emote.EmoteState;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.player.PlayerModel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Draws the jointed emote arm in place of the vanilla one that {@link EmoteArmMixin} hides.
 *
 * <p>Targets {@code Model} rather than {@code PlayerModel} because {@code renderToBuffer} is
 * declared — and final — on the base class; there is no override on PlayerModel to inject into. The
 * body of the method is therefore shared by every model in the game, so this checks the receiver is
 * actually a player model before doing anything.
 */
@Mixin(Model.class)
public abstract class EmoteArmRenderMixin {
    /**
     * Runs after the model's own parts are drawn, so the replacement arm lands in the same buffer,
     * with the same light, overlay and render type as the body it belongs to.
     */
    @Inject(method = "renderToBuffer(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V",
            at = @At("TAIL"))
    private void relay$renderJointedArm(PoseStack matrices, VertexConsumer consumer,
                                        int light, int overlay, int color, CallbackInfo ci) {
        if (!EmoteState.isEmoting()) {
            return;
        }
        // Shared method: every model in the game runs through here, so narrow to the player's.
        if (!(((Object) this) instanceof PlayerModel)) {
            return;
        }
        // ...and to the specific player whose arms were just hidden. Without this the jointed arms
        // were drawn for every player on screen, on top of their still-visible vanilla ones.
        if (!EmoteRenderer.shouldRenderArms()) {
            return;
        }
        EmoteRenderer.renderArms(matrices, consumer, light, overlay);
    }
}
