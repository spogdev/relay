package dev.spog.teamlocator.client.gui;

import dev.spog.teamlocator.client.RelayLang;
import dev.spog.teamlocator.client.TeamLocatorClient;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.SpriteIconButton;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;

/**
 * The pause menu's small button for the Relay menu's groups, drawn as the mod's icon. It sits left of the menu, on the row of
 * Mod Menu's button where there is one and of Options otherwise.
 */
@Environment(EnvType.CLIENT)
public final class PauseGroupsButton {
    private static final int SIZE = 20;
    private static final int GAP = 4;
    /** The icon without its background, shadowed like other small buttons' icons. */
    private static final Identifier ICON = Identifier.fromNamespaceAndPath("relay", "pause_groups");
    /** After Mod Menu has added its button and moved the others. */
    private static final Identifier LATE = Identifier.fromNamespaceAndPath("relay", "pause_button");

    private PauseGroupsButton() {
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.addPhaseOrdering(Event.DEFAULT_PHASE, LATE);
        ScreenEvents.AFTER_INIT.register(LATE, (client, screen, width, height) -> {
            if (!(screen instanceof PauseScreen)) {
                return;
            }
            var widgets = Screens.getWidgets(screen);
            AbstractWidget row = null;
            // Back to Game spans the menu, so its left edge is the menu's, whichever row the button goes on.
            AbstractWidget column = null;
            for (var widget : widgets) {
                if (widget.getMessage().getString().equals(RelayLang.text("relay.groups.pause_button").getString())) {
                    return;
                }
                if (widget.getMessage().getContents() instanceof TranslatableContents text) {
                    if (text.getKey().equals("modmenu.title")) {
                        row = widget;
                    } else if (row == null && text.getKey().equals("menu.options")) {
                        row = widget;
                    } else if (text.getKey().equals("menu.returnToGame")) {
                        column = widget;
                    }
                }
            }
            // Absent when the pause screen is only the "Game Paused" title.
            if (row != null && column != null) {
                widgets.add(create(screen, column.getX() - SIZE - GAP, row.getY()));
            }
        });
    }

    private static AbstractWidget create(Screen pauseScreen, int x, int y) {
        SpriteIconButton button = SpriteIconButton.builder(RelayLang.text("relay.groups.pause_button"),
                        pressed -> Minecraft.getInstance().setScreenAndShow(new RelayMenuScreen(pauseScreen,
                                TeamLocatorClient.CONFIG, false, RelayMenuScreen.Tab.GROUPS)), true)
                .width(SIZE)
                .sprite(ICON, SIZE, SIZE)
                .withTootip()
                .build();
        button.setPosition(x, y);
        return button;
    }
}
