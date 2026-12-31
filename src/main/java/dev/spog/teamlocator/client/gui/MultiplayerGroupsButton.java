package dev.spog.teamlocator.client.gui;

import dev.spog.teamlocator.client.RelayLang;
import dev.spog.teamlocator.client.TeamLocatorClient;
import dev.spog.teamlocator.client.config.TeamConfig;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;

/**
 * A Groups button in a corner of the multiplayer screen, the one the config picks, opening the Relay menu on every
 * group the player is in, under a heading per server.
 */
@Environment(EnvType.CLIENT)
public final class MultiplayerGroupsButton {
    private static final int WIDTH = 80;
    private static final int HEIGHT = 20;
    /** The narrowest the button gets and still shows its label. */
    private static final int MIN_WIDTH = 44;
    private static final int MARGIN = 6;
    private static final int GAP = 4;
    /** The button last added, so a resize moves it instead of adding another. */
    private static ButtonWidget current;

    private MultiplayerGroupsButton() {
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            var config = TeamLocatorClient.CONFIG;
            if (!(screen instanceof MultiplayerScreen) || !config.groupsButton) {
                return;
            }
            boolean right = config.groupsButtonPosition == TeamConfig.ButtonCorner.TOP_RIGHT
                    || config.groupsButtonPosition == TeamConfig.ButtonCorner.BOTTOM_RIGHT;
            boolean bottom = config.groupsButtonPosition == TeamConfig.ButtonCorner.BOTTOM_LEFT
                    || config.groupsButtonPosition == TeamConfig.ButtonCorner.BOTTOM_RIGHT;
            var widgets = Screens.getButtons(screen);
            int y = bottom ? height - HEIGHT - MARGIN : MARGIN;
            // The screen's own buttons take most of the footer on a narrow window, so this one shrinks into what is
            // left beside them, and goes to the top corner when that is too little to hold its label.
            int room = width;
            for (var widget : widgets) {
                if (widget != current && widget.getY() < y + HEIGHT && widget.getY() + widget.getHeight() > y) {
                    room = Math.min(room, right ? width - widget.getX() - widget.getWidth() : widget.getX());
                }
            }
            room -= MARGIN + GAP;
            if (bottom && room < MIN_WIDTH) {
                y = MARGIN;
                room = WIDTH;
            }
            int w = Math.max(MIN_WIDTH, Math.min(WIDTH, room));
            int x = right ? width - w - MARGIN : MARGIN;
            // Fabric fires this on resize too, and the multiplayer screen keeps its widgets through a resize.
            if (current != null && widgets.contains(current)) {
                current.setPosition(x, y);
                current.setWidth(w);
                // Also fired on the way back from the menu. The click left the button focused, and a focused button
                // draws highlighted, so drop that focus.
                if (screen.getFocused() == current) {
                    screen.setFocused(null);
                }
                return;
            }
            // Vanilla's own button, so it looks like the rest of the screen's.
            current = ButtonWidget.builder(RelayLang.text("relay.groups.button"),
                            button -> client.setScreen(new RelayMenuScreen(screen, TeamLocatorClient.CONFIG,
                                    true, RelayMenuScreen.Tab.GROUPS)))
                    .dimensions(x, y, w, HEIGHT)
                    .build();
            widgets.add(current);
        });
    }
}
