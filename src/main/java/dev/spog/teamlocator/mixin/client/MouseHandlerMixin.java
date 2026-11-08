package dev.spog.teamlocator.mixin.client;

import dev.spog.teamlocator.client.PingWheel;
import dev.spog.teamlocator.client.TeamLocatorClient;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * While the ping wheel is open the mouse steers its selection, and the camera stays still.
 *
 * <p>The movement is handed to the wheel and the turn skipped. The caller clears the accumulated
 * movement after this, as it does after an ordinary turn, so none of it reaches the camera later.
 */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {
    @Shadow
    private double accumulatedDX;
    @Shadow
    private double accumulatedDY;

    @Inject(method = "turnPlayer", at = @At("HEAD"), cancellable = true)
    private void relay$steerPingWheel(double movementTime, CallbackInfo ci) {
        PingWheel wheel = PingWheel.INSTANCE;
        if (!wheel.isOpen()) {
            return;
        }
        wheel.move(accumulatedDX, accumulatedDY, TeamLocatorClient.CONFIG.pingWheelSnapDistance,
                TeamLocatorClient.CONFIG.pingWheelCentreSnapback);
        accumulatedDX = 0;
        accumulatedDY = 0;
        ci.cancel();
    }
}
