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
        PlayerModel self = (PlayerModel) (Object) this;

        // Suppress vanilla's own arm cubes with skipDraw rather than visible. The replacement is
        // drawn from inside ModelPart.render on these very parts, and an invisible part returns
        // before it renders at all — hiding them would take the hook with them. skipDraw keeps the
        // part in the transform hierarchy, and running, while drawing none of its own geometry.
        this.rightArm.skipDraw = emoting;
        this.leftArm.skipDraw = emoting;
        // Sleeves are separate parts, so they have to go too or the outer skin layer would hang in
        // the air where the arms used to be. Nothing hooks these, so plain visibility is fine.
        self.rightSleeve.visible = !emoting;
        self.leftSleeve.visible = !emoting;

        // Identify the parts for the render hook, which sees only a bare ModelPart.
        EmoteRenderer.setArmParts(emoting ? this.rightArm : null, emoting ? this.leftArm : null);

        if (emoting) {
            relay$poseLowerBody();
        } else {
            relay$restoreOuterLayers();
        }
    }

    /**
     * Puts the outer skin layers back on the parts they clothe once the emote stops.
     *
     * <p>Needed because the model instance is shared and reused for every player drawn this frame.
     * Vanilla's own setupAnim rewrites the legs and body each time, so those recover by themselves —
     * but it never touches the jacket or trouser layers, which this mixin is the only thing writing.
     * Left alone they would keep the final emote frame's rotation forever, and since the instance is
     * shared, a tilted jacket would appear on <em>every</em> player, not just the one who danced.
     */
    private void relay$restoreOuterLayers() {
        PlayerModel self = (PlayerModel) (Object) this;
        self.rightPants.loadPose(this.rightLeg.storePose());
        self.leftPants.loadPose(this.leftLeg.storePose());
        self.jacket.loadPose(this.body.storePose());
    }

    /**
     * Poses the legs and trunk from the animation.
     *
     * <p>Unlike the arms these need no replacement geometry: a leg is a single cuboid and the emote
     * only swings it at the hip, which is exactly what vanilla's own part rotation does. So this
     * overwrites the rotations vanilla's walk/idle animation just set, at TAIL, rather than
     * substituting parts.
     *
     * <p>The head is deliberately left alone. It tracks where the player is looking, and overriding
     * that would fight the camera every frame — an emote should not take the player's view away from
     * them.
     */
    private void relay$poseLowerBody() {
        long elapsed = EmoteState.elapsedMillis();
        var right = EmoteRenderer.legPose(elapsed, true);
        var left = EmoteRenderer.legPose(elapsed, false);
        var body = EmoteRenderer.bodyPose(elapsed);

        this.rightLeg.xRot = (float) Math.toRadians(right.hipX());
        this.rightLeg.zRot = (float) Math.toRadians(right.hipZ());
        this.leftLeg.xRot = (float) Math.toRadians(left.hipX());
        this.leftLeg.zRot = (float) Math.toRadians(left.hipZ());

        this.body.xRot = (float) Math.toRadians(body.leanX());
        this.body.zRot = (float) Math.toRadians(body.leanZ());
        this.body.yRot = (float) Math.toRadians(body.yaw());

        // The outer skin layers are separate parts that must track the parts they clothe, or the
        // jacket and trouser legs stay behind while the body moves. Older versions had
        // ModelPart.copyFrom for this; it is gone in 26.1, so the pose is transferred through the
        // storePose/loadPose pair, which carries the same position, rotation and scale.
        PlayerModel self = (PlayerModel) (Object) this;
        self.rightPants.loadPose(this.rightLeg.storePose());
        self.leftPants.loadPose(this.leftLeg.storePose());
        self.jacket.loadPose(this.body.storePose());
    }

}
