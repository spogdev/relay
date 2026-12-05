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
            int x = right ? width - WIDTH - 6 : 6;
            int y = bottom ? height - HEIGHT - 6 : 6;
            // Vanilla's own button, so it looks like the rest of the screen's.
            Screens.getButtons(screen).add(ButtonWidget.builder(RelayLang.text("relay.groups.button"),
                            button -> client.setScreen(new RelayMenuScreen(screen, TeamLocatorClient.CONFIG,
                                    true, RelayMenuScreen.Tab.GROUPS)))
                    .dimensions(x, y, WIDTH, HEIGHT)
                    .build());
        });
    }
}
