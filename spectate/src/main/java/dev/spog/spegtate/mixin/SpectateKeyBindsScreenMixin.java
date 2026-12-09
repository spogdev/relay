package dev.spog.spegtate.mixin;

import dev.spog.spegtate.SpectateLang;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Opens this addon's keybind-name window for the initial build of the controls screen.
 *
 * <p>A near-copy of Relay's equivalent, and intentionally so: the addon used to rely on Relay
 * opening the window for it, which meant its keybind rows rendered as raw keys without Relay
 * installed. Owning the window costs this duplication and buys independence.
 *
 * <p>Two mods injecting the same methods is fine -- both are {@code @Inject}, neither cancels, and
 * each sets its own flag.
 *
 * <p>{@code addContents} is where the screen constructs its keybind list, so wrapping it is what
 * lets the rows resolve their names. It is targeted in preference to the list's own constructor
 * because an {@code @At("HEAD")} injection into a constructor runs before {@code super()}, where
 * {@code this} does not exist yet; Mixin requires such a handler to be static and refuses to apply
 * otherwise, which would fail the whole mixin and take the screen down with it.
 *
 * <p>The window closes in a {@code finally}, so a build that throws part-way cannot leave it open for
 * the rest of the session, where every later lookup would answer.
 */
@Mixin(KeyBindsScreen.class)
public abstract class SpectateKeyBindsScreenMixin {
    /**
     * Opens the window around the build, and closes it however the build ends. 26.4's screen no
     * longer draws through a method of its own, so the render-pass clear that used to catch a build
     * that threw has nothing to hook: the {@code finally} does that job instead.
     */
    @WrapMethod(method = "addContents")
    private void spegtate$resolveNamesWhileBuilding(Operation<Void> original) {
        SpectateLang.setResolvingKeybinds(true);
        try {
            original.call();
        } finally {
            SpectateLang.setResolvingKeybinds(false);
        }
    }
}
