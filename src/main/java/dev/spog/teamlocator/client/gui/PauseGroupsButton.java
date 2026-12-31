package dev.spog.teamlocator.client.gui;

import dev.spog.teamlocator.client.RelayLang;
import dev.spog.teamlocator.client.TeamLocatorClient;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.SpriteIconButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.Identifier;

/** The pause menu's small button for the Relay menu's groups, drawn as the mod's icon. */
@Environment(EnvType.CLIENT)
public final class PauseGroupsButton {
    private static final int SIZE = 20;
    /** The icon without its background, shadowed like the other small buttons' icons. */
    private static final Identifier ICON = Identifier.fromNamespaceAndPath("relay", "pause_groups");

    private PauseGroupsButton() {
    }

    /** The button for {@code pauseScreen}, which closing the menu goes back to. */
    public static SpriteIconButton create(Screen pauseScreen) {
        SpriteIconButton button = SpriteIconButton.builder(RelayLang.text("relay.groups.pause_button"),
                        pressed -> Minecraft.getInstance().setScreenAndShow(new RelayMenuScreen(pauseScreen,
                                TeamLocatorClient.CONFIG, false, RelayMenuScreen.Tab.GROUPS)), true)
                .width(SIZE)
                .sprite(ICON, SIZE, SIZE)
                .withTootip()
                .build();
        return button;
    }
}
