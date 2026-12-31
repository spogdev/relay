package dev.spog.teamlocator.test;

import dev.spog.spore.ui.toast.SporeToast;
import dev.spog.spore.ui.widget.SporeButton;
import dev.spog.teamlocator.client.RelayLang;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.InputType;
import com.google.gson.JsonParser;
import dev.spog.teamlocator.client.RelaySettings;
import dev.spog.teamlocator.client.TeamLocatorClient;
import dev.spog.teamlocator.client.trust.TrustEntry;
import dev.spog.teamlocator.client.gui.RelayMenuScreen;
import dev.spog.teamlocator.client.gui.TeamLocatorConfigScreen;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;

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
        // Screens are looked at straight after acting on them, so nothing glides.
        dev.spog.spore.ui.screen.Glide.enabled = false;
        if (!Selected.run(ConfigScreenGameTest.class)) {
            return;
        }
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

        // The Trust List tab's notice: its "groups" opens the Groups menu, and Escape comes back.
        // The Discord, Modrinth and Ko-fi buttons beside Done name themselves and open their pages.
        context.runOnClient(client -> screen.openTabForTest(TeamLocatorConfigScreen.Tab.LOCATIONS));
        java.util.List<java.net.URI> opened = new java.util.ArrayList<>();
        var opener = dev.spog.teamlocator.client.gui.LinkButton.opener;
        dev.spog.teamlocator.client.gui.LinkButton.opener = opened::add;
        int linkScale = context.computeOnClient(client -> (int) client.getWindow().getGuiScale());
        java.util.List<int[]> links = context.computeOnClient(client -> screen.linksForTest());
        String[] linkNames = {"discord", "modrinth", "kofi"};
        for (int i = 0; i < links.size(); i++) {
            context.getInput().setCursorPos((links.get(i)[0] + 10) * linkScale, (links.get(i)[1] + 10) * linkScale);
            context.waitTicks(2);
            context.takeScreenshot("relay-link-" + linkNames[i]);
            context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
            context.waitTicks(2);
        }
        dev.spog.teamlocator.client.gui.LinkButton.opener = opener;
        if (!opened.toString().equals("[https://discord.com/invite/3sdSqVqPwq, https://modrinth.com/mod/relay,"
                + " https://ko-fi.com/spogdev]")) {
            throw new AssertionError("the link buttons open Discord, Modrinth then Ko-fi, got " + opened);
        }

        // Maximum Distance: thousands of blocks along the slider, no limit at its right end.
        context.runOnClient(client -> screen.openTabForTest(TeamLocatorConfigScreen.Tab.LOCATIONS));
        context.waitTicks(2);
        int[] bar = context.computeOnClient(client -> screen.maxDistanceBarForTest());
        for (int[] pick : new int[][] {{2, 1}, {49, 10}, {54, 15}, {146, 100}, {150, 0}, {16, 4}}) {
            context.getInput().setCursorPos((bar[0] + pick[0]) * linkScale, (bar[1] + 8) * linkScale);
            context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
            context.waitTicks(2);
            int got = context.computeOnClient(client -> TeamLocatorClient.CONFIG.playerMarkerMaxThousands);
            if (got != pick[1]) {
                throw new AssertionError("a click " + pick[0] + " along picks " + pick[1] + "k, got " + got);
            }
        }
        context.takeScreenshot("relay-distance");
        context.runOnClient(client -> {
            var alpha = (java.util.function.DoubleToIntFunction)
                    dev.spog.teamlocator.client.render.TeammateIconRenderer::fadeAlphaForTest;
            if (alpha.applyAsInt(3999) != 255 || alpha.applyAsInt(4001) != 0 || alpha.applyAsInt(5) != 0) {
                throw new AssertionError("markers show between the minimum and the maximum only");
            }
            TeamLocatorClient.CONFIG.playerMarkerMaxThousands = 0;
            if (alpha.applyAsInt(50000) != 255) {
                throw new AssertionError("no maximum shows a marker at any distance");
            }
        });

        // General: the two buttons, the status in the corner, and Force Reconnection's description.
        context.runOnClient(client -> screen.openTabForTest(TeamLocatorConfigScreen.Tab.GENERAL));
        context.waitTicks(2);
        int[][] buttons = context.computeOnClient(client -> screen.generalButtonsForTest());
        context.getInput().setCursorPos((buttons[0][0] + 10) * linkScale, (buttons[0][1] + 8) * linkScale);
        context.waitTicks(20);
        context.takeScreenshot("relay-general");
        context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(2);
        context.runOnClient(client -> {
            if (TeamLocatorClient.RELAY.status() == dev.spog.teamlocator.client.net.RelayClient.Status.DISCONNECTED) {
                throw new AssertionError("Force Reconnection leaves the client trying");
            }
        });
        context.takeScreenshot("relay-general-reconnect");

        context.runOnClient(client -> {
            TeamLocatorClient.RELAY.setBannedForTest(true);
            if (TeamLocatorClient.RELAY.status() != dev.spog.teamlocator.client.net.RelayClient.Status.BANNED) {
                throw new AssertionError("a ban is named, not called reconnecting");
            }
        });
        context.waitTicks(2);
        context.takeScreenshot("relay-general-banned");
        context.runOnClient(client -> TeamLocatorClient.RELAY.setBannedForTest(false));

        // A custom ping colour: offered to pay for while the relay has a payment link, chosen once paid.
        java.util.List<java.net.URI> paidTo = new java.util.ArrayList<>();
        var linkOpener = dev.spog.teamlocator.client.gui.LinkButton.opener;
        dev.spog.teamlocator.client.gui.LinkButton.opener = paidTo::add;
        var before = TeamLocatorClient.CONFIG.relaySettings;
        context.runOnClient(client -> {
            var settings = new dev.spog.teamlocator.client.RelaySettings();
            settings.supportLink = "https://buy.stripe.com/test_link";
            settings.supportMinimumPence = 500;
            TeamLocatorClient.CONFIG.relaySettings = settings;
            screen.openTabForTest(TeamLocatorConfigScreen.Tab.PINGS);
        });
        context.waitTicks(2);
        int[] unlock = context.computeOnClient(client -> screen.unlockButtonForTest());
        context.getInput().setCursorPos((unlock[0] + 100) * linkScale, (unlock[1] + 8) * linkScale);
        context.waitTicks(5);
        context.takeScreenshot("relay-ping-unlock");
        context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(2);
        context.runOnClient(client -> {
            String link = paidTo.toString();
            if (!link.equals("[https://buy.stripe.com/test_link?client_reference_id="
                    + client.getUser().getProfileId() + "]")) {
                throw new AssertionError("the payment link names the player, got " + link);
            }
        });
        context.getInput().setCursorPos(0, 0);
        context.runOnClient(client -> {
            TeamLocatorClient.CONFIG.pingColorIndex = 5;
            TeamLocatorClient.CONFIG.pingCustomColor = "#FF00AA";
            var self = client.getUser().getProfileId();
            if (dev.spog.teamlocator.client.PingPalette.own(self).equals("#ff00aa")) {
                throw new AssertionError("a custom colour needs paying for");
            }
            TeamLocatorClient.RELAY.setCustomColorForTest(true);
            if (!dev.spog.teamlocator.client.PingPalette.own(self).equals("#ff00aa")) {
                throw new AssertionError("a paid custom colour is used");
            }
        });
        context.waitTicks(2);
        context.takeScreenshot("relay-ping-custom");

        // The swatch beside Custom opens the picker: hue strip, square and hex all set the colour.
        int[] swatch = context.computeOnClient(client -> screen.pingSwatchForTest());
        check(swatch != null, "a paid custom colour has a swatch to pick it with");
        context.getInput().setCursorPos((swatch[0] + 10) * linkScale, (swatch[1] + 10) * linkScale);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(3);
        int[] areas = context.computeOnClient(client -> screen.pickerForTest());
        check(areas != null, "clicking the swatch opens the picker");
        context.getInput().setCursorPos((areas[4] + 3) * linkScale, areas[1] * linkScale);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.getInput().setCursorPos((areas[0] + areas[2] - 1) * linkScale, areas[1] * linkScale);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(2);
        context.runOnClient(client -> check(TeamLocatorClient.CONFIG.pingCustomColor.equals("#ff0000"),
                "the top of the strip and corner of the square are red, got "
                        + TeamLocatorClient.CONFIG.pingCustomColor));
        context.getInput().setCursorPos(areas[0] * linkScale, (areas[1] + areas[3] - 1) * linkScale);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(2);
        context.runOnClient(client -> check(TeamLocatorClient.CONFIG.pingCustomColor.equals("#000000"),
                "the bottom of the square is black"));
        int[] hex = context.computeOnClient(client -> screen.pickerHexForTest());
        context.getInput().setCursorPos(hex[0] * linkScale, hex[1] * linkScale);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.getInput().pressKey(InputConstants.KEY_END);
        for (int i = 0; i < 7; i++) {
            context.getInput().pressKey(InputConstants.KEY_BACKSPACE);
        }
        context.getInput().typeChars("#33cc88");
        context.waitTicks(3);
        context.runOnClient(client -> check(TeamLocatorClient.CONFIG.pingCustomColor.equals("#33cc88"),
                "a typed colour is used, got " + TeamLocatorClient.CONFIG.pingCustomColor));
        context.takeScreenshot("relay-ping-picker");
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        context.waitTicks(2);
        context.runOnClient(client -> check(screen.pickerForTest() == null && client.gui.screen() == screen,
                "Escape closes only the picker"));
        context.getInput().setCursorPos((swatch[0] + 10) * linkScale, (swatch[1] + 10) * linkScale);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(2);
        context.getInput().setCursorPos(2, 2);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(2);
        context.runOnClient(client -> {
            check(screen.pickerForTest() == null, "a click outside closes the picker");
            TeamLocatorClient.CONFIG.pingColorIndex = 0;
        });
        context.waitTicks(2);
        context.runOnClient(client -> check(screen.pingSwatchForTest() == null,
                "a palette colour's swatch opens nothing"));
        context.getInput().setCursorPos(0, 0);
        context.runOnClient(client -> {
            if (screen.unlockButtonForTest() != null) {
                throw new AssertionError("nothing left to unlock once paid");
            }
            TeamLocatorClient.RELAY.setCustomColorForTest(false);
            TeamLocatorClient.CONFIG.pingColorIndex = 0;
            TeamLocatorClient.CONFIG.relaySettings = before;
        });
        dev.spog.teamlocator.client.gui.LinkButton.opener = linkOpener;

        // With motion back on, a tab change is caught mid-slide, then settled.
        context.runOnClient(client -> {
            dev.spog.spore.ui.screen.Glide.enabled = true;
            screen.openTabForTest(TeamLocatorConfigScreen.Tab.CHAT);
        });
        context.waitTicks(2);
        context.takeScreenshot("relay-slide-mid");
        context.waitTicks(40);
        context.takeScreenshot("relay-slide-done");
        context.runOnClient(client -> dev.spog.spore.ui.screen.Glide.enabled = false);

        context.runOnClient(client -> screen.openTabForTest(TeamLocatorConfigScreen.Tab.TRUST));
        context.waitTicks(3);
        int[] link = context.computeOnClient(client -> screen.bannerLinkForTest());
        check(link != null, "the Trust List tab shows the notice with its groups link");
        context.getInput().setCursorPos((link[0] + link[2]) / 2.0, (link[1] + link[3]) / 2.0);
        context.waitTicks(2);
        context.takeScreenshot("relay-trust-notice-hover");
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(3);
        context.runOnClient(client -> check(client.gui.screen() instanceof RelayMenuScreen menu
                        && menu.tabForTest() == RelayMenuScreen.Tab.GROUPS,
                "the notice's groups link opens the Groups menu"));
        context.takeScreenshot("relay-trust-notice-groups");
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        context.waitTicks(3);
        context.runOnClient(client -> check(client.gui.screen() == screen, "Escape goes back to the settings"));
        context.getInput().setCursorPos(0, 0);

        // The pointer in the empty middle of a row, away from both label and control, so the
        // screenshot shows the whole row lighting up rather than only the part under the cursor.
        // Rows by y on the HUD tab: Position (hand-drawn), Alignment (dropdown), Grow Upward
        // (switch).
        context.runOnClient(client -> screen.openTabForTest(TeamLocatorConfigScreen.Tab.HUD));
        int[] hoverRows = {89, 138, 161};
        String[] hoverNames = {"position", "alignment", "grow-upward"};
        for (int i = 0; i < hoverRows.length; i++) {
            context.getInput().setCursorPos(400, hoverRows[i]);
            context.waitTicks(5);
            context.takeScreenshot("relay-hover-" + hoverNames[i]);
        }

        // The pointer on the Size label, a hand-drawn row, explains it like the library's rows.
        context.runOnClient(client -> screen.openTabForTest(TeamLocatorConfigScreen.Tab.HUD));
        context.getInput().setCursorPos(28, 115);
        context.waitTicks(5);
        context.takeScreenshot("relay-hover-size-label");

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

        // Reset to Default asks first, then puts every setting back and keeps group preferences.
        context.runOnClient(client -> screen.askToResetForTest());
        context.waitTicks(5);
        context.takeScreenshot("relay-reset-confirm");
        context.runOnClient(client -> {
            TeamLocatorClient.CONFIG.prefs("test-group").muted = true;
            TeamLocatorClient.CONFIG.hudScale = 1.7;
            TeamLocatorClient.CONFIG.chatPrefix = "!";
            screen.resetToDefault();
            check(TeamLocatorClient.CONFIG.hudScale == 1.0, "a setting is back to its default");
            check("#".equals(TeamLocatorClient.CONFIG.chatPrefix), "and another");
            check(TeamLocatorClient.CONFIG.prefs("test-group").muted, "group preferences are kept");
            TeamLocatorClient.CONFIG.groupPrefs.remove("test-group");
        });
        context.waitTicks(5);

        doneBeatsWhatIsBehindIt(context);
        relayControlsTheScreen(context);

        // The harness requires the client to end on the title screen, so one
        // test cannot leave a screen open for the next to trip over.
        context.setScreen(TitleScreen::new);
        context.waitForScreen(TitleScreen.class);
    }

    /**
     * On a window short enough that the Groups tab scrolls, its dropdowns and switch pass under
     * Done; at every scroll position a click on Done must still close the screen.
     */
    private static void doneBeatsWhatIsBehindIt(ClientGameTestContext context) {
        context.runOnClient(client -> {
            client.options.guiScale().set(3);
            client.resizeGui();
        });
        for (int notches = 0; notches <= 12; notches++) {
            TeamLocatorConfigScreen screen = context.computeOnClient(client ->
                    new TeamLocatorConfigScreen(null, TeamLocatorClient.CONFIG));
            context.setScreen(() -> screen);
            context.runOnClient(client -> screen.openTabForTest(TeamLocatorConfigScreen.Tab.GROUPS));
            context.waitTicks(2);
            double scale = context.computeOnClient(client -> (double) client.getWindow().getGuiScale());
            SporeButton done = context.computeOnClient(client -> screen.children().stream()
                    .filter(SporeButton.class::isInstance).map(SporeButton.class::cast)
                    .filter(b -> b.getMessage().getString().equals("Done"))
                    .findFirst().orElseThrow());
            context.getInput().setCursorPos((done.getX() + done.getWidth() / 2.0) * scale,
                    (done.getY() + done.getHeight() / 2.0) * scale);
            for (int i = 0; i < notches; i++) {
                context.getInput().scroll(-1.0);
                context.waitTick();
            }
            context.waitTicks(3);
            if (notches == 3) {
                context.takeScreenshot("relay-done-over-rows");
            }
            context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
            context.waitTicks(3);
            check(context.computeOnClient(client -> client.gui.screen() != screen),
                    "Done closes the screen after " + notches + " notches of scrolling");
        }
        context.getInput().setCursorPos(0, 0);
        context.runOnClient(client -> {
            client.options.guiScale().set(1);
            client.resizeGui();
        });
        context.waitTicks(3);
    }

    /**
     * The relay switches trust lists off and places banners, as it does over the socket: the tab
     * goes, the saved list stops counting, and each banner shows above the row it names.
     */
    private static void relayControlsTheScreen(ClientGameTestContext context) {
        UUID listed = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
        TeamLocatorConfigScreen before = context.computeOnClient(client -> {
            TeamLocatorClient.CONFIG.global.trusted.clear();
            TrustEntry entry = new TrustEntry(listed, "Notch");
            entry.mutePings = true;
            TeamLocatorClient.CONFIG.global.trusted.add(entry);
            return new TeamLocatorConfigScreen(null, TeamLocatorClient.CONFIG);
        });
        context.setScreen(() -> before);
        context.waitForScreen(TeamLocatorConfigScreen.class);
        context.runOnClient(client -> {
            before.openTabForTest(TeamLocatorConfigScreen.Tab.TRUST);
            check(TeamLocatorClient.CONFIG.alertTrustSet().contains(listed), "the list counts while on");
            RelaySettings.apply(RelaySettings.parse(JsonParser.parseString("""
                    {"type":"client-config","trustList":false,"banners":[
                      {"tab":"general","text":"Top of General. This one is long enough to need a second line, \
                    with a link to [your groups](groups), and a third if the window is narrow."},
                      {"tab":"locations","before":"share_location","text":"Above Share Location\nOn two lines."},
                      {"tab":"chat","before":"bottom","text":"At the bottom of Chat."},
                      {"tab":"groups","before":"section.groups_button","text":"Above the Groups button section."},
                      {"tab":"hud","before":"hud_scale","text":"Above Size."},
                      {"tab":"pings","before":"no_such_row","text":"An unknown row puts this at the bottom."},
                      {"tab":"trust","text":"Never seen."}]}""").getAsJsonObject()));
            check(!TeamLocatorClient.CONFIG.alertTrustSet().contains(listed), "and not once switched off");
            check(!TeamLocatorClient.CONFIG.mutedPingSet().contains(listed), "nor does its mute");
            check(TeamLocatorClient.CONFIG.nameFor(listed) == null, "nor the name it saved");
            check(TeamLocatorClient.CONFIG.global.trusted.size() == 1, "the saved list is kept");
        });
        context.waitTicks(5);
        TeamLocatorConfigScreen screen = context.computeOnClient(client -> {
            check(client.gui.screen() instanceof TeamLocatorConfigScreen open && open != before,
                    "an open settings screen is rebuilt without the tab");
            return (TeamLocatorConfigScreen) client.gui.screen();
        });
        for (String tab : new String[] {"GENERAL", "LOCATIONS", "CHAT", "GROUPS", "HUD", "PINGS"}) {
            context.runOnClient(client -> screen.openTabForTest(TeamLocatorConfigScreen.Tab.valueOf(tab)));
            context.waitTicks(5);
            context.takeScreenshot("relay-banner-" + tab.toLowerCase(Locale.ROOT));
        }

        context.runOnClient(client -> screen.openTabForTest(TeamLocatorConfigScreen.Tab.GENERAL));
        context.waitTicks(5);
        int[] link = context.computeOnClient(client -> screen.bannerLinkForTest());
        context.getInput().setCursorPos((link[0] + link[2]) / 2.0, (link[1] + link[3]) / 2.0);
        context.waitTicks(2);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(3);
        context.runOnClient(client -> check(client.gui.screen() instanceof RelayMenuScreen menu
                && menu.tabForTest() == RelayMenuScreen.Tab.GROUPS, "a banner's link opens the Groups menu"));
        context.getInput().setCursorPos(0, 0);

        context.runOnClient(client -> {
            RelaySettings.apply(null);
            check(TeamLocatorClient.CONFIG.alertTrustSet().contains(listed), "back on, the list counts again");
            TeamLocatorClient.CONFIG.global.trusted.clear();
            TeamLocatorClient.CONFIG.save();
        });
    }

    /** The pixels a button covers in a screenshot taken at GUI scale 1. */
    private static void check(boolean ok, String what) {
        System.out.println("ConfigScreenGameTest " + (ok ? "ok: " : "FAILED: ") + what);
        if (!ok) {
            throw new AssertionError(what);
        }
    }
}
