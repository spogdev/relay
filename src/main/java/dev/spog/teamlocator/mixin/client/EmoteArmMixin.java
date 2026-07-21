package dev.spog.teamlocator.mixin.client;

import dev.spog.teamlocator.client.emote.EmoteRenderer;
import dev.spog.teamlocator.client.emote.EmoteState;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Swaps the vanilla single-cuboid arm for a two-segment jointed one while an emote is playing.
 *
 * <p>Vanilla's arm cannot bend — it is one cuboid with a single pivot at the shoulder — so a bent
 * pose needs different geometry rather than different rotations. Rather than replace the whole
 * player model (which would mean re-implementing armor, capes, held items and every other layer),
 * this hides only the arm parts and draws the replacement in the same place.
 *
 * <p>Everything is keyed off {@link EmoteState}: when no emote is playing this injects nothing
 * visible, restores {@code visible} on the parts it touched, and the stock renderer runs untouched.
 * That "snap back to normal" property is deliberate — a prototype that leaves the model in a broken
 * state when disabled would be worse than no prototype.
 */
@Mixin(PlayerModel.class)
public abstract class EmoteArmMixin extends HumanoidModel<AvatarRenderState> {
    // Never constructed; the superclass ctor exists only to satisfy the compiler for the mixin.
    private EmoteArmMixin() {
        super(null);
    }

    /**
     * Hide the vanilla arm for the duration of an emote so it cannot z-fight with the jointed one
     * drawn over it, and restore it as soon as the emote stops.
     *
     * <p>Restoring unconditionally rather than only on the falling edge keeps this robust: the model
     * instance is shared and reused across entities and frames, so a part left invisible by an emote
     * that ended mid-frame would otherwise strand an armless player on screen.
     */
    @Inject(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;)V",
            at = @At("TAIL"))
    private void relay$hideArmWhileEmoting(AvatarRenderState state, CallbackInfo ci) {
        boolean emoting = EmoteRenderer.appliesTo(state) && EmoteState.isEmoting();
        // Hand the decision to the render pass, which sees no render state and otherwise cannot
        // tell whose model it is about to draw.
        EmoteRenderer.setArmsHidden(emoting);
        // Sleeves are separate parts from the arms, so all four have to go or the outer skin layer
        // would hang in the air where the arms used to be.
        this.rightArm.visible = !emoting;
        this.leftArm.visible = !emoting;
        PlayerModel self = (PlayerModel) (Object) this;
        self.rightSleeve.visible = !emoting;
        self.leftSleeve.visible = !emoting;
    }

}
