package dev.spog.teamlocator.mixin.client;

import com.llamalad7.mixinextras.sugar.Local;
import dev.spog.teamlocator.client.gui.PauseGroupsButton;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Puts the Groups button in the pause menu's row of small icon buttons. */
@Mixin(PauseScreen.class)
public abstract class PauseScreenMixin extends Screen {
    private PauseScreenMixin(Component title) {
        super(title);
    }

    /** Just before the row is placed in the menu, when vanilla's own buttons are already in it. */
    @Inject(method = "createPauseMenu", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/layouts/LayoutSettings;alignHorizontallyCenter()"
                    + "Lnet/minecraft/client/gui/layouts/LayoutSettings;"))
    private void relay$addGroupsButton(CallbackInfo ci, @Local LinearLayout belt) {
        belt.addChild(PauseGroupsButton.create(this));
    }
}
