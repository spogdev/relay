package dev.spog.teamlocator.test;

import dev.spog.teamlocator.client.TeamLocatorClient;
import dev.spog.teamlocator.client.config.TeamConfig;
import dev.spog.teamlocator.client.config.TrustEntry;
import dev.spog.teamlocator.client.groups.Group;
import dev.spog.teamlocator.client.groups.Groups;
import dev.spog.teamlocator.client.gui.RelayMenuScreen;
import dev.spog.spore.ui.widget.SporeButton;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;

import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;

/**
 * Groups on a real server: the trust they give, how the trust list overrides them, and every view
 * of the Relay menu -- the cards, the menus, the settings page, the inherited trust rows, the
 * multiplayer screen's button and its every-server list. The relay is not involved: the group
 * cache is filled as if it had answered.
 */
public class GroupsGameTest implements FabricClientGameTest {
    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final UUID JEB = UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");
    private static final UUID DINNERBONE = UUID.fromString("61699b2e-d327-4a01-9f1e-0ea8c3f06bc6");
    private static final UUID GRUMM = UUID.fromString("e6b5c088-0680-44df-9e1b-9bf11792291b");
    private static final UUID ALEX = UUID.fromString("6ab43178-89fd-4905-97f6-0f67d9d76fd9");
    private static final UUID STEVE = UUID.fromString("8667ba71-b85a-4004-af54-457a9734eed7");

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!Selected.run(GroupsGameTest.class)) {
            return;
        }
        context.runOnClient(client -> {
            client.options.guiScale().set(1);
            client.resizeGui();
        });
        try (TestDedicatedServerContext server = context.worldBuilder().createServer()) {
            try (TestDedicatedServerConnection connection = server.connect()) {
                context.waitTicks(5);
                context.runOnClient(client -> {
                    String scope = TeamConfig.currentRelayScope();
                    UUID self = client.getUser().getProfileId();
                    TeamConfig config = TeamLocatorClient.CONFIG;
                    config.groupPrefs.clear();
                    config.activeMode = TeamConfig.Mode.GLOBAL;
                    config.globalShareEnabled = true;
                    config.global.trusted.clear();
                    // Notch has an entry of his own, unmuted and shared with: it decides for him.
                    config.global.trusted.add(new TrustEntry(NOTCH, "Notch"));
                    Groups.clearForTest();

                    Group crew = group("a1", "Base Crew", scope, "Test Server", self, true,
                            member(self, client.getUser().getName()), member(NOTCH, "Notch"),
                            member(JEB, "jeb_"), member(DINNERBONE, "Dinnerbone"),
                            member(GRUMM, "Grumm"), member(ALEX, "Alex"), member(STEVE, "Steve"));
                    crew.invited.add(member(UUID.randomUUID(), "Herobrine"));
                    Groups.putForTest(crew, Set.of(self, NOTCH, JEB));
                    Groups.putForTest(group("b2", "Raid Team", scope, "Test Server", NOTCH, false,
                            member(self, client.getUser().getName()), member(NOTCH, "Notch"),
                            member(JEB, "jeb_")), Set.of());
                    Groups.putForTest(group("c3", "Farmers", "5.6.7.8:25565", "Example SMP", ALEX, true,
                            member(self, client.getUser().getName()), member(ALEX, "Alex")), Set.of());
                    Groups.inviteForTest(new Groups.Invite("d4", "Builders", "Example SMP",
                            "5.6.7.8:25565", "Dinnerbone"));

                    check(Groups.here().size() == 2, "only this server's groups count here");
                    check(Groups.online("b2").contains(self),
                            "you are online in a group on the server you are on, before the relay says so");
                    check(!Groups.online("c3").contains(self), "but not in one on another server");

                    // The trust groups give.
                    Set<UUID> sharing = config.effectiveSharingSet();
                    Set<UUID> alerts = config.alertTrustSet();
                    check(sharing.containsAll(Set.of(JEB, DINNERBONE, GRUMM, ALEX, STEVE)),
                            "a sharing group shares with its members");
                    check(!sharing.contains(self) && !alerts.contains(self), "never with yourself");
                    check(alerts.containsAll(Set.of(NOTCH, JEB, DINNERBONE, STEVE)),
                            "every member is trusted for pings and chat");
                    check(!alerts.contains(UUID.fromString("00000000-0000-0000-0000-000000000001")),
                            "no stranger is");

                    // Muting Base Crew mutes its members, except Notch, whose own entry is unmuted,
                    // and jeb_, whom Raid Team still has unmuted.
                    config.prefs("a1").muted = true;
                    Set<UUID> muted = config.mutedPingSet();
                    check(muted.containsAll(Set.of(DINNERBONE, GRUMM, ALEX, STEVE)),
                            "a muted group mutes its members");
                    check(!muted.contains(NOTCH), "the trust list unmutes over a muted group");
                    check(!muted.contains(JEB), "a member is muted only when all their groups mute them");
                    config.prefs("b2").mutedMembers.add(JEB.toString());
                    check(config.mutedPingSet().contains(JEB), "muted in each group, muted");

                    // Hidden in Base Crew only: Raid Team does not share, so jeb_ is no longer shared with.
                    config.prefs("a1").hiddenMembers.add(JEB.toString());
                    check(!config.effectiveSharingSet().contains(JEB), "hiding a member stops sharing");
                    config.globalShareEnabled = false;
                    check(!config.effectiveSharingSet().contains(DINNERBONE), "the share switch still stops it all");
                    config.globalShareEnabled = true;

                    // An entry overrides: hidden in the list, so not shared with, whatever the group says.
                    TrustEntry notch = config.global.trusted.get(0);
                    notch.hidden = true;
                    check(!config.effectiveSharingSet().contains(NOTCH), "the trust list hides over a group");
                    notch.hidden = false;

                    var inherited = config.inheritedHere();
                    check(!inherited.containsKey(NOTCH) && inherited.containsKey(GRUMM),
                            "the trust list shows group members it has no entry for");
                    config.prefs("a1").muted = false;
                    config.prefs("b2").mutedMembers.clear();
                });

                RelayMenuScreen menu = context.computeOnClient(client -> RelayMenuScreen.inGame());
                context.setScreen(() -> menu);
                context.waitTicks(3);
                context.runOnClient(client -> check(!menu.isPauseScreen(), "the popup does not pause"));
                context.takeScreenshot("relay-groups-ingame");

                // A double click on the name of a group you own starts renaming it.
                context.getInput().setCursorPos(245, 172);
                context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
                context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
                context.waitTicks(2);
                context.runOnClient(client -> check("a1".equals(menu.renamingForTest()),
                        "a double click on the name starts renaming, got " + menu.renamingForTest()));
                context.takeScreenshot("relay-groups-renaming");
                context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE);
                context.waitTicks(2);
                context.runOnClient(client -> check(menu.renamingForTest() == null, "Escape stops renaming"));

                // A real right click on a member opens their menu; its first line gives a nickname.
                context.getInput().setCursorPos(300, 227);
                context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_RIGHT);
                context.waitTicks(2);
                context.runOnClient(client -> check(
                        menu.lastMenuForTest().equals(java.util.List.of("Nickname", "Transfer Ownership", "Kick")),
                        "a right click on a member opens Nickname, Transfer Ownership, Kick; got "
                                + menu.lastMenuForTest()));
                context.takeScreenshot("relay-groups-right-click");
                context.getInput().setCursorPos(310, 235);
                context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
                context.waitTicks(2);
                context.runOnClient(client -> check(NOTCH.toString().equals(menu.nicknamingForTest()),
                        "Nickname puts a box in the member's row, got " + menu.nicknamingForTest()));
                context.getInput().typeChars("Boss");
                context.waitTicks(1);
                context.takeScreenshot("relay-groups-nickname");
                context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_RETURN);
                context.waitTicks(2);
                context.runOnClient(client -> {
                    check("Boss".equals(TeamLocatorClient.CONFIG.nicknames.get(NOTCH.toString())),
                            "Enter keeps the nickname");
                    check(menu.nicknamingForTest() == null, "and closes the box");
                });
                context.takeScreenshot("relay-groups-nicknamed");
                context.runOnClient(client -> TeamLocatorClient.CONFIG.nicknames.remove(NOTCH.toString()));

                context.runOnClient(client -> menu.openMemberMenuForTest("a1", "Dinnerbone", 330, 200));
                context.waitTicks(2);
                context.takeScreenshot("relay-groups-member-menu");

                context.runOnClient(client -> {
                    menu.closeMenuForTest();
                    menu.openCreateForTest();
                });
                context.waitTicks(1);
                context.getInput().typeChars("Night Shift");
                context.waitTicks(1);
                context.takeScreenshot("relay-groups-create");
                context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE);
                context.waitTicks(1);
                context.runOnClient(client -> menu.askToLeaveForTest("a1"));
                context.waitTicks(2);
                context.takeScreenshot("relay-groups-leave-confirm");

                // A fresh screen for the settings page, rather than answering the question.
                RelayMenuScreen settings = context.computeOnClient(client -> RelayMenuScreen.inGame());
                context.setScreen(() -> settings);
                context.waitTicks(2);
                context.runOnClient(client -> settings.openSettingsForTest("a1"));
                context.waitTicks(2);
                context.takeScreenshot("relay-groups-settings");
                context.runOnClient(client -> settings.openSettingsForTest("b2"));
                context.waitTicks(2);
                context.takeScreenshot("relay-groups-settings-not-owner");

                context.runOnClient(client -> settings.openTabForTest(RelayMenuScreen.Tab.TRUST));
                context.waitTicks(2);
                context.takeScreenshot("relay-groups-trust-inherited");
                context.setScreen(() -> null);
            }
        }

        // From the multiplayer screen: its button, then every group under its server.
        JoinMultiplayerScreen multiplayer = context.computeOnClient(client ->
                new JoinMultiplayerScreen(new TitleScreen()));
        context.setScreen(() -> multiplayer);
        context.waitTicks(3);
        context.runOnClient(client -> {
            boolean found = false;
            for (var child : new ArrayList<>(multiplayer.children())) {
                if (child instanceof SporeButton button && button.getMessage().getString().equals("Groups")) {
                    found = true;
                }
            }
            check(found, "the multiplayer screen has a Groups button");
        });
        context.takeScreenshot("relay-groups-multiplayer-button");
        RelayMenuScreen everywhere = context.computeOnClient(client ->
                new RelayMenuScreen(multiplayer, TeamLocatorClient.CONFIG, true, RelayMenuScreen.Tab.GROUPS));
        context.setScreen(() -> everywhere);
        context.waitTicks(3);
        context.takeScreenshot("relay-groups-every-server");
        context.runOnClient(client -> Groups.clearForTest());
        context.setScreen(() -> null);
    }

    private static Group group(String id, String name, String server, String label, UUID owner,
                               boolean sharing, Group.Member... members) {
        Group g = new Group();
        g.id = id;
        g.rev = 1;
        g.name = name;
        g.server = server;
        g.label = label;
        g.owner = owner.toString();
        g.sharing = sharing;
        for (Group.Member m : members) {
            g.members.add(m);
        }
        return g;
    }

    private static Group.Member member(UUID id, String name) {
        Group.Member m = new Group.Member();
        m.id = id.toString();
        m.name = name;
        return m;
    }

    private static void check(boolean ok, String what) {
        // Printed as well as thrown, so a failure is easy to find in the client log.
        System.out.println("GroupsGameTest " + (ok ? "ok: " : "FAILED: ") + what);
        if (!ok) {
            throw new AssertionError(what);
        }
    }
}
