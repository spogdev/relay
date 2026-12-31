package dev.spog.teamlocator.test;

import dev.spog.teamlocator.client.ArmorPiece;
import dev.spog.teamlocator.client.ClientState;
import dev.spog.teamlocator.client.RelayToasts;
import dev.spog.teamlocator.client.SeenPlayers;
import dev.spog.teamlocator.client.TeamLocatorClient;
import dev.spog.teamlocator.client.TrackedPos;
import dev.spog.teamlocator.client.config.TeamConfig;
import dev.spog.teamlocator.client.trust.TrustEntry;
import dev.spog.teamlocator.client.groups.Group;
import dev.spog.teamlocator.client.groups.Groups;
import dev.spog.teamlocator.client.gui.RelayMenuScreen;
import dev.spog.teamlocator.client.gui.TeamLocatorConfigScreen;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.resources.Identifier;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Every Relay screen at several window sizes and GUI scales, for checking by eye that nothing
 * overlaps, overflows or gets cut off. Asserts nothing about the pixels; the screenshots are named
 * {@code layout-<width>x<height>-s<scale>-<screen>}.
 */
public class LayoutGameTest implements FabricClientGameTest {
    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final UUID JEB = UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");
    private static final UUID DINNERBONE = UUID.fromString("61699b2e-d327-4a01-9f1e-0ea8c3f06bc6");
    private static final UUID GRUMM = UUID.fromString("e6b5c088-0680-44df-9e1b-9bf11792291b");
    /**
     * One size only on 26.4: the test API's resizeWindow changes the size the game sees but not the
     * window's surface, and the Vulkan renderer loses its device the frame after. The other branches
     * sweep three sizes with the same layout code.
     */
    private static final int[][] WINDOWS = {{854, 480}};
    /** 0 is Auto, the largest that fits. */
    private static final int[] SCALES = {1, 2, 3, 4, 0};

    @Override
    public void runTest(ClientGameTestContext context) {
        // Screens are looked at straight after acting on them, so nothing glides.
        dev.spog.spore.ui.screen.Glide.enabled = false;
        if (!Selected.run(LayoutGameTest.class)) {
            return;
        }
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            context.waitTicks(20);
            context.runOnClient(client -> setUp(client.getUser().getProfileId(), client.getUser().getName()));
            Set<String> seen = new HashSet<>();
            for (int[] window : WINDOWS) {
                context.getInput().resizeWindow(window[0], window[1]);
                for (int scale : SCALES) {
                    context.runOnClient(client -> {
                        client.options.guiScale().set(scale);
                        client.resizeGui();
                    });
                    context.waitTicks(3);
                    int effective = context.computeOnClient(client -> (int) client.getWindow().getGuiScale());
                    String prefix = "layout-" + window[0] + "x" + window[1] + "-s" + effective + "-";
                    if (!seen.add(prefix)) {
                        continue; // Auto, or a scale too big for the window, came out as one already shot
                    }
                    shootAll(context, prefix);
                }
            }
            context.getInput().resizeWindow(854, 480);
            context.runOnClient(client -> {
                client.options.guiScale().set(0);
                client.resizeGui();
                Groups.clearForTest();
                ClientState.reset();
                TeamLocatorClient.CONFIG.global.trusted.clear();
                TeamLocatorClient.CONFIG.groupPrefs.remove("lay1");
            });
        }
    }

    private static void shootAll(ClientGameTestContext context, String prefix) {
        context.getInput().setCursorPos(0, 0);
        // The last size's toasts would otherwise still be up over this one's settings.
        context.runOnClient(client -> client.gui.toastManager().clear());
        TeamLocatorConfigScreen config = context.computeOnClient(client ->
                new TeamLocatorConfigScreen(null, TeamLocatorClient.CONFIG));
        context.setScreen(() -> config);
        context.waitTicks(2);
        for (TeamLocatorConfigScreen.Tab tab : TeamLocatorConfigScreen.Tab.values()) {
            context.runOnClient(client -> config.openTabForTest(tab));
            context.waitTicks(2);
            context.takeScreenshot(prefix + "config-" + tab.name().toLowerCase(Locale.ROOT));
        }

        RelayMenuScreen menu = context.computeOnClient(client -> RelayMenuScreen.inGame());
        context.setScreen(() -> menu);
        context.waitTicks(3);
        context.takeScreenshot(prefix + "menu-groups");
        context.runOnClient(client -> menu.openChatForTest("lay1"));
        context.waitTicks(2);
        context.takeScreenshot(prefix + "menu-chat");
        context.runOnClient(client -> menu.openSettingsForTest("lay1"));
        context.waitTicks(2);
        context.takeScreenshot(prefix + "menu-settings");
        context.runOnClient(client -> menu.openTabForTest(RelayMenuScreen.Tab.INVITES));
        context.waitTicks(2);
        context.takeScreenshot(prefix + "menu-invites");
        // The invite popup with as many suggestions as it ever shows.
        context.runOnClient(client -> menu.openInviteForTest("lay1"));
        context.waitTicks(1); // the box takes no typing until it has been drawn once
        context.getInput().typeChars("play");
        context.waitTicks(2);
        context.takeScreenshot(prefix + "menu-invite-suggestions");

        JoinMultiplayerScreen multiplayer = context.computeOnClient(client ->
                new JoinMultiplayerScreen(new TitleScreen()));
        context.setScreen(() -> multiplayer);
        context.waitTicks(3);
        context.takeScreenshot(prefix + "multiplayer");
        RelayMenuScreen everyServer = context.computeOnClient(client ->
                new RelayMenuScreen(multiplayer, TeamLocatorClient.CONFIG, true, RelayMenuScreen.Tab.GROUPS));
        context.setScreen(() -> everyServer);
        context.waitTicks(3);
        context.takeScreenshot(prefix + "multiplayer-groups");

        context.setScreen(() -> null);
        context.runOnClient(client -> {
            positions(client.player.getX(), client.player.getY(), client.player.getZ());
            RelayToasts.updateAvailable(3);
            RelayToasts.groupInvite("Dinnerbone", "The Longest Group Name Ok");
        });
        context.waitTicks(15);
        context.takeScreenshot(prefix + "hud-toasts");
    }

    /** Groups, chat, an invite and a trust list, with names as long as they can be. */
    private static void setUp(UUID self, String me) {
        TeamConfig cfg = TeamLocatorClient.CONFIG;
        cfg.hudEnabled = true;
        cfg.hudShowHealth = true;
        cfg.hudShowCoords = true;
        cfg.hudArmorDisplay = TeamConfig.ArmorDisplay.ALL;
        String scope = TeamConfig.currentRelayScope();
        Group crew = group("lay1", "The Longest Group Name Ok", scope, self,
                member(self, me), member(NOTCH, "Notch"), member(JEB, "jeb_"),
                member(DINNERBONE, "Dinnerbone"), member(GRUMM, "ABCDEFGHIJKLMNOP"));
        crew.invited.add(member(UUID.randomUUID(), "Herobrine"));
        Groups.putForTest(crew, Set.of(self, NOTCH, JEB));
        Groups.putForTest(group("lay2", "Raid Team", scope, NOTCH, member(self, me), member(NOTCH, "Notch")),
                Set.of());
        Groups.putForTest(group("lay3", "Farmers", "5.6.7.8:25565", GRUMM, member(self, me),
                member(GRUMM, "ABCDEFGHIJKLMNOP")), Set.of());
        Groups.eventForTest(crew, GRUMM, "ABCDEFGHIJKLMNOP", "", "joined");
        Groups.chatForTest(crew, NOTCH, "Notch", "Anyone up for the nether tonight? @" + me + " are you in?");
        Groups.chatForTest(crew, GRUMM, "ABCDEFGHIJKLMNOP",
                "A long message to see how the chat wraps when a line runs past the edge of the window "
                        + "at every size and scale, with no break in WordsThatAreReallyQuiteLongIndeed.");
        Groups.chatForTest(crew, self, me, "on my way");
        Groups.inviteForTest(new Groups.Invite("lay4", "Builders Of The Far North", "Example SMP",
                "5.6.7.8:25565", "Dinnerbone", DINNERBONE.toString()));
        for (int i = 1; i <= 8; i++) {
            SeenPlayers.add(scope, new UUID(0x4000L, i), "PlayerNumber_00" + i);
        }
        cfg.global.trusted.clear();
        cfg.global.trusted.add(new TrustEntry(NOTCH, "Notch"));
        cfg.global.trusted.add(new TrustEntry(GRUMM, "ABCDEFGHIJKLMNOP"));
    }

    private static void positions(double x, double y, double z) {
        List<ArmorPiece> armor = List.of(
                new ArmorPiece("head", "minecraft:diamond_helmet", 40, 363),
                new ArmorPiece("chest", "minecraft:diamond_chestplate", 300, 528),
                new ArmorPiece("legs", "minecraft:iron_leggings", 0, 225),
                new ArmorPiece("feet", "minecraft:iron_boots", 150, 195));
        Identifier overworld = Identifier.withDefaultNamespace("overworld");
        ClientState.updatePosition(new TrackedPos(NOTCH, -12345678, 64, 29999999, overworld, armor, 14.0f, "#2654e3"));
        ClientState.updatePosition(new TrackedPos(JEB, -88, 31, 512, Identifier.withDefaultNamespace("the_nether"),
                List.of(), 20.0f, null));
        ClientState.updatePosition(new TrackedPos(GRUMM, x + 6, y, z, overworld, armor, 3.0f, "#3cb44b"));
    }

    private static Group group(String id, String name, String server, UUID owner, Group.Member... members) {
        Group g = new Group();
        g.id = id;
        g.rev = 1;
        g.name = name;
        g.server = server;
        g.label = "Test Server";
        g.owner = owner.toString();
        g.sharing = true;
        g.members.addAll(List.of(members));
        return g;
    }

    private static Group.Member member(UUID id, String name) {
        Group.Member m = new Group.Member();
        m.id = id.toString();
        m.name = name;
        return m;
    }
}
