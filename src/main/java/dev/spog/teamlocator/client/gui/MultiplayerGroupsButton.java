package dev.spog.teamlocator.client.gui;

import dev.spog.spore.ui.widget.SporeButton;
import dev.spog.teamlocator.client.RelayLang;
import dev.spog.teamlocator.client.TeamLocatorClient;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;

/**
 * A Groups button in the top-right corner of the multiplayer screen, opening the Relay menu on every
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
            if (!(screen instanceof JoinMultiplayerScreen)) {
                return;
            }
            Screens.getWidgets(screen).add(new SporeButton(width - WIDTH - 6, 6, WIDTH, HEIGHT,
                    RelayLang.text("relay.groups.button"), SporeButton.Style.PANEL,
                    button -> client.setScreenAndShow(new RelayMenuScreen(screen, TeamLocatorClient.CONFIG,
                            true, RelayMenuScreen.Tab.GROUPS))));
        });
    }
}
