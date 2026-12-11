package dev.spog.teamlocator.client.gui;

import dev.spog.teamlocator.client.RelayLang;
import dev.spog.teamlocator.client.TeamLocatorClient;
import dev.spog.teamlocator.client.config.TeamConfig;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;

/**
 * A Groups button in a corner of the multiplayer screen, the one the config picks, opening the Relay menu on every
 * group the player is in, under a heading per server.
 */
@Environment(EnvType.CLIENT)
public final class MultiplayerGroupsButton {
    private static final int WIDTH = 80;
    private static final int HEIGHT = 20;
    /** The button last added, so a resize moves it instead of adding another. */
    private static Button current;

    private MultiplayerGroupsButton() {
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            var config = TeamLocatorClient.CONFIG;
            if (!(screen instanceof JoinMultiplayerScreen) || !config.groupsButton) {
                return;
            }
            boolean right = config.groupsButtonPosition == TeamConfig.ButtonCorner.TOP_RIGHT
                    || config.groupsButtonPosition == TeamConfig.ButtonCorner.BOTTOM_RIGHT;
            boolean bottom = config.groupsButtonPosition == TeamConfig.ButtonCorner.BOTTOM_LEFT
                    || config.groupsButtonPosition == TeamConfig.ButtonCorner.BOTTOM_RIGHT;
            int x = right ? width - WIDTH - 6 : 6;
            int y = bottom ? height - HEIGHT - 6 : 6;
            // Fabric fires this on resize too, and the multiplayer screen keeps its widgets through a resize.
            var widgets = Screens.getWidgets(screen);
            if (current != null && widgets.contains(current)) {
                current.setPosition(x, y);
                // Also fired on the way back from the menu. The click left the button focused, and a focused button
                // draws highlighted, so drop that focus.
                if (screen.getFocused() == current) {
                    screen.setFocused(null);
                }
                return;
            }
            // Vanilla's own button, so it looks like the rest of the screen's.
            current = Button.builder(RelayLang.text("relay.groups.button"),
                            button -> client.setScreenAndShow(new RelayMenuScreen(screen, TeamLocatorClient.CONFIG,
                                    true, RelayMenuScreen.Tab.GROUPS)))
                    .bounds(x, y, WIDTH, HEIGHT)
                    .build();
            widgets.add(current);
        });
    }
}
