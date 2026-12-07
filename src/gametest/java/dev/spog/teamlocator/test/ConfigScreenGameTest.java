package dev.spog.teamlocator.test;

import dev.spog.spore.ui.toast.SporeToast;
import dev.spog.spore.ui.widget.SporeButton;
import dev.spog.teamlocator.client.RelayLang;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.InputType;
import dev.spog.teamlocator.client.TeamLocatorClient;
import dev.spog.teamlocator.client.config.TrustEntry;
import dev.spog.teamlocator.client.gui.TeamLocatorConfigScreen;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;

/**
 * Opens the settings screen and visits every tab in a real client.
 *
 * <p>The screen moved onto SporeUI, which means every row is now drawn by the
 * library rather than by this mod. Compiling proves the call sites match; it
 * proves nothing about whether the panel still paints, because all of that
 * happens inside {@code render}, which the compiler checks and never runs.
 *
 * <p>It asserts nothing about the pixels. A screenshot comparison would need
 * regenerating on every deliberate change, and what is worth catching here is
 * a screen that throws or lays out wrongly -- which is what looking at the
 * screenshots catches.
 */
public class ConfigScreenGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        if (!Selected.run(ConfigScreenGameTest.class)) {
            return;
        }
        // Two trust entries, so the Trust tab draws rows rather than its empty-list line. One is
        // muted and hidden and one is left at the defaults, so both switch states and the remove
        // X are in the screenshot. Set in memory only; nothing is saved.
        context.runOnClient(client -> {
            var trusted = TeamLocatorClient.CONFIG.global.trusted;
            trusted.clear();
            TrustEntry muted = new TrustEntry(
                    UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5"), "Notch");
            muted.mutePings = true;
            muted.hidden = true;
            trusted.add(muted);
            trusted.add(new TrustEntry(
                    UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6"), "jeb_"));
        });

        // Built on the client thread: the constructor reaches
        // MinecraftClient.getInstance() for the font its text boxes measure
        // with, which throws off it.
        TeamLocatorConfigScreen screen = context.computeOnClient(client ->
                new TeamLocatorConfigScreen(null, TeamLocatorClient.CONFIG));
        context.setScreen(() -> screen);
        context.waitForScreen(TeamLocatorConfigScreen.class);

        // GUI scale 1, so the panel is measured at the size a player on a
        // normal window sees. The harness runs an 854x480 window, which at
        // the default scale of 2 is only 427x240 logical -- short enough that
        // every tab overflows and the test would be screenshotting a
        // scrollbar rather than the layout.
        context.runOnClient(client -> {
            client.options.guiScale().set(1);
            client.resizeGui();
        });
        context.waitTicks(5);

        for (TeamLocatorConfigScreen.Tab tab : TeamLocatorConfigScreen.Tab.values()) {
            context.runOnClient(client -> screen.openTabForTest(tab));
            context.waitTicks(5);
            context.takeScreenshot("relay-" + tab.name().toLowerCase(Locale.ROOT));
        }

        // The pointer in the empty middle of a row, away from both label and control, so the
        // screenshot shows the whole row lighting up rather than only the part under the cursor.
        // Rows by y on the HUD tab: Position (hand-drawn), Alignment (dropdown), Grow Upward
        // (switch); then Add Player on the Trust tab, which is hand-drawn too.
        context.runOnClient(client -> screen.openTabForTest(TeamLocatorConfigScreen.Tab.HUD));
        int[][] hoverRows = {{89, 0}, {138, 0}, {161, 0}, {92, 1}};
        String[] hoverNames = {"position", "alignment", "grow-upward", "add-player"};
        for (int i = 0; i < hoverRows.length; i++) {
            if (hoverRows[i][1] == 1) {
                context.runOnClient(client -> screen.openTabForTest(TeamLocatorConfigScreen.Tab.TRUST));
            }
            context.getInput().setCursorPos(400, hoverRows[i][0]);
            context.waitTicks(5);
            context.takeScreenshot("relay-hover-" + hoverNames[i]);
        }

        // The pointer on the Size label, a hand-drawn row, explains it like the library's rows.
        context.runOnClient(client -> screen.openTabForTest(TeamLocatorConfigScreen.Tab.HUD));
        context.getInput().setCursorPos(28, 115);
        context.waitTicks(5);
        context.takeScreenshot("relay-hover-size-label");
        context.runOnClient(client -> screen.openTabForTest(TeamLocatorConfigScreen.Tab.TRUST));
        // A name typed and Add pressed: the lookup's status shows left of the box, on screen.
        context.getInput().setCursorPos(697, 92);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.getInput().typeChars("NoSuchPlayerXyz");
        context.getInput().setCursorPos(798, 92);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(2);
        context.takeScreenshot("relay-add-status");

        // The Alignment list open over the rows below it, with the pointer on the list: nothing
        // under it may light up.
        // A frame first, so the dropdown has been laid out where the click lands.
        context.runOnClient(client -> screen.openTabForTest(TeamLocatorConfigScreen.Tab.HUD));
        context.waitTicks(5);
        context.getInput().setCursorPos(750, 139);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(5);
        context.getInput().setCursorPos(740, 172);
        context.waitTicks(5);
        context.takeScreenshot("relay-list-over-rows");
        context.getInput().setCursorPos(750, 139);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(5);
        context.getInput().setCursorPos(0, 0);

        // A toast, once it has finished sliding in, for the screenshot.
        context.runOnClient(client -> SporeToast.show(Component.literal("Connection lost"),
                Component.literal("Relay will keep trying to reconnect")));
        context.waitTicks(20);
        context.takeScreenshot("spore-toast");

        // Clicking a button focuses it, which must not leave it lit once the pointer has gone. Done
        // with real input, at GUI scale 1, so the cursor and the screenshot share the screen's pixels.
        SporeButton reset = context.computeOnClient(client -> screen.children().stream()
                .filter(SporeButton.class::isInstance).map(SporeButton.class::cast)
                .filter(b -> b.getMessage().getString().equals(RelayLang.text("relay.config.reset").getString()))
                .findFirst().orElseThrow());
        context.getInput().setCursorPos(0, 0);
        context.waitTicks(5);
        int[] idle = pixels(context.takeScreenshot("relay-reset-idle"), reset);
        context.getInput().setCursorPos(reset.getX() + 5, reset.getY() + 5);
        context.waitTicks(5);
        int[] hovered = pixels(context.takeScreenshot("relay-reset-hovered"), reset);
        check(!Arrays.equals(idle, hovered), "the pointer lights a button");
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(5);
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        context.getInput().setCursorPos(0, 0);
        context.waitTicks(5);
        int[] clicked = pixels(context.takeScreenshot("relay-reset-clicked"), reset);
        check(context.computeOnClient(client -> reset.isFocused()), "the click focused the button");
        check(Arrays.equals(idle, clicked), "a clicked button is not left lit");
        context.runOnClient(client -> client.setLastInputType(InputType.KEYBOARD_TAB));
        context.waitTicks(5);
        int[] tabbed = pixels(context.takeScreenshot("relay-reset-tabbed"), reset);
        check(!Arrays.equals(idle, tabbed), "keyboard focus still lights a button");

        // Reset to Default asks first, then puts every setting back and keeps the trust list.
        context.runOnClient(client -> screen.askToResetForTest());
        context.waitTicks(5);
        context.takeScreenshot("relay-reset-confirm");
        context.runOnClient(client -> {
            TeamLocatorClient.CONFIG.hudScale = 1.7;
            TeamLocatorClient.CONFIG.chatPrefix = "!";
            screen.resetToDefault();
            check(TeamLocatorClient.CONFIG.hudScale == 1.0, "a setting is back to its default");
            check("#".equals(TeamLocatorClient.CONFIG.chatPrefix), "and another");
            check(TeamLocatorClient.CONFIG.global.trusted.size() == 2, "the trust list is kept");
        });
        context.waitTicks(5);

        // The harness requires the client to end on the title screen, so one
        // test cannot leave a screen open for the next to trip over.
        context.setScreen(TitleScreen::new);
        context.waitForScreen(TitleScreen.class);
        // A muted player is hidden everywhere, so leaving Notch muted would hide him from the tests
        // that follow.
        context.runOnClient(client -> TeamLocatorClient.CONFIG.global.trusted.clear());
    }

    /** The pixels a button covers in a screenshot taken at GUI scale 1. */
    private static int[] pixels(Path screenshot, SporeButton button) {
        try {
            return ImageIO.read(screenshot.toFile()).getRGB(button.getX(), button.getY(),
                    button.getWidth(), button.getHeight(), null, 0, button.getWidth());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void check(boolean ok, String what) {
        System.out.println("ConfigScreenGameTest " + (ok ? "ok: " : "FAILED: ") + what);
        if (!ok) {
            throw new AssertionError(what);
        }
    }
}
