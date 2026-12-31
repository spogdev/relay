package dev.spog.teamlocator.test;

import com.mojang.blaze3d.platform.InputConstants;
import dev.spog.teamlocator.client.JoinChecks;
import dev.spog.teamlocator.client.Mentions;
import dev.spog.teamlocator.client.SeenPlayers;
import dev.spog.teamlocator.client.Skins;
import dev.spog.teamlocator.client.TeamLocatorClient;
import dev.spog.teamlocator.client.config.TeamConfig;
import dev.spog.teamlocator.client.groups.Group;
import dev.spog.teamlocator.client.groups.Groups;
import dev.spog.teamlocator.client.gui.RelayMenuScreen;
import net.minecraft.client.gui.components.Button;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.PauseScreen;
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
    /** Where Notch's face is in the first row, and the chat's title, at GUI scale 1. */
    private static final UUID HYPIXEL = UUID.fromString("f7c77d99-9f15-4a66-a87d-c4a51ef30d19");
    /** The other-servers separator: shut, at the foot of the page; open, under this server's two cards. */
    private static final int ELSEWHERE_X = 427;
    private static final int ELSEWHERE_Y = 394;
    private static final int ELSEWHERE_OPEN_Y = 188;
    private static final int FACE_X = 291;
    private static final int FACE_Y = 119;
    private static final int TITLE_X = 427;
    private static final int TITLE_Y = 83;
    /** The speaker button in the chat's header, left of the cog. */
    private static final int MUTE_X = 611;
    private static final int MUTE_Y = 82;
    /** The Cancel text on the invited player's row of the settings page. */
    private static final int CANCEL_X = 628;
    private static final int CANCEL_Y = 208;
    private static final UUID STEVE = UUID.fromString("8667ba71-b85a-4004-af54-457a9734eed7");

    @Override
    public void runTest(ClientGameTestContext context) {
        // Screens are looked at straight after acting on them, so nothing glides.
        dev.spog.spore.ui.screen.Glide.enabled = false;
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
                // In no group here: the box still fills the page, and says so in its middle.
                context.runOnClient(client -> Groups.clearForTest());
                RelayMenuScreen none = context.computeOnClient(client -> RelayMenuScreen.inGame());
                context.setScreen(() -> none);
                context.waitTicks(3);
                context.takeScreenshot("relay-groups-none");
                context.runOnClient(client -> {
                    String scope = TeamConfig.currentRelayScope();
                    UUID self = client.getUser().getProfileId();
                    TeamConfig config = TeamLocatorClient.CONFIG;
                    config.groupPrefs.clear();
                    config.globalShareEnabled = true;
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
                            "5.6.7.8:25565", "Dinnerbone", DINNERBONE.toString()));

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
                            "every member may ping and chat");
                    check(!alerts.contains(UUID.fromString("00000000-0000-0000-0000-000000000001")),
                            "no stranger is");

                    // Muting Base Crew mutes its members, except Notch and jeb_, whom Raid Team
                    // still has unmuted.
                    config.prefs("a1").muted = true;
                    Set<UUID> muted = config.mutedPingSet();
                    check(muted.containsAll(Set.of(DINNERBONE, GRUMM, ALEX, STEVE)),
                            "a muted group mutes its members");
                    check(!muted.contains(NOTCH) && !muted.contains(JEB),
                            "a member is muted only when all their groups mute them");
                    config.prefs("b2").mutedMembers.add(JEB.toString());
                    check(config.mutedPingSet().contains(JEB), "muted in each group, muted");

                    // Hidden in Base Crew only: Raid Team does not share, so jeb_ is no longer shared with.
                    config.prefs("a1").hiddenMembers.add(JEB.toString());
                    check(!config.effectiveSharingSet().contains(JEB), "hiding a member stops sharing");
                    config.globalShareEnabled = false;
                    check(!config.effectiveSharingSet().contains(DINNERBONE), "the share switch still stops it all");
                    config.globalShareEnabled = true;

                    check(config.nameFor(GRUMM).equals("Grumm"), "a member's name comes from their group");
                    check(config.nameFor(ALEX).equals("Alex"), "from a group on another server too");
                    config.prefs("a1").muted = false;
                    config.prefs("b2").mutedMembers.clear();
                });

                RelayMenuScreen menu = context.computeOnClient(client -> RelayMenuScreen.inGame());
                context.setScreen(() -> menu);
                context.waitTicks(3);
                context.runOnClient(client -> check(!menu.isPauseScreen(), "the popup does not pause"));
                context.takeScreenshot("relay-groups-ingame");

                // The dropdown under this server's groups shows those of other servers.
                context.getInput().setCursorPos(ELSEWHERE_X, ELSEWHERE_Y);
                context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
                context.waitTicks(2);
                context.runOnClient(client -> check(menu.showElsewhereForTest(), "a click opens the dropdown"));
                context.takeScreenshot("relay-groups-elsewhere");
                context.getInput().setCursorPos(ELSEWHERE_X, ELSEWHERE_OPEN_Y);
                context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
                context.waitTicks(2);
                context.runOnClient(client -> check(!menu.showElsewhereForTest(), "a second click shuts it"));

                // Hovering a face names its player above it.
                context.getInput().setCursorPos(FACE_X, FACE_Y);
                context.waitTicks(2);
                context.runOnClient(client -> check("jeb_".equals(menu.faceTipForTest()),
                        "hovering a face names its player, got " + menu.faceTipForTest()));
                context.takeScreenshot("relay-groups-face-tooltip");

                // From the pause menu: its small button opens the groups, and closing them goes back.
                PauseScreen pause = context.computeOnClient(client -> new PauseScreen(true));
                context.setScreen(() -> pause);
                context.waitTicks(3);
                context.takeScreenshot("relay-pause-menu");
                AbstractWidget small = context.computeOnClient(client -> pause.children().stream()
                        .filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast)
                        .filter(widget -> widget.getMessage().getString().equals("Relay Groups"))
                        .findFirst().orElse(null));
                check(small != null, "the pause menu has the Groups button");
                double pauseScale = context.computeOnClient(client -> (double) client.getWindow().getGuiScale());
                context.getInput().setCursorPos((small.getX() + small.getWidth() / 2) * pauseScale,
                        (small.getY() + small.getHeight() / 2) * pauseScale);
                context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
                context.waitTicks(2);
                context.runOnClient(client -> check(client.gui.screen() instanceof RelayMenuScreen,
                        "the pause menu button opens the Relay menu"));
                context.runOnClient(client -> client.gui.screen().onClose());
                context.waitTicks(2);
                context.runOnClient(client -> check(client.gui.screen() == pause, "closing it goes back to the pause menu"));
                context.setScreen(() -> menu);
                context.waitTicks(2);

                // A click on a group's row opens its chat.
                context.runOnClient(client -> {
                    UUID self = client.getUser().getProfileId();
                    Group crew = Groups.get("a1");
                    Groups.eventForTest(crew, GRUMM, "Grumm", "", "invited");
                    Groups.eventForTest(crew, GRUMM, "Grumm", "", "joined");
                    Groups.eventForTest(crew, JEB, "jeb_", "", "kicked");
                    Groups.eventForTest(crew, JEB, "jeb_", "", "left");
                    Groups.chatForTest(crew, NOTCH, "Notch", "Anyone up for the nether tonight?");
                    Groups.chatForTest(crew, JEB, "jeb_", "I'll bring the obsidian");
                    Groups.chatForTest(crew, self, client.getUser().getName(),
                            "Sure, meet at the portal by spawn in ten minutes. Bring food and a spare pick, "
                                    + "the last trip ate through both of mine.");
                });
                context.getInput().setCursorPos(240, 118);
                context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
                context.waitTicks(2);
                context.runOnClient(client -> check("a1".equals(menu.chatForForTest()),
                        "a click on the row opens the group's chat, got " + menu.chatForForTest()));
                context.runOnClient(client -> menu.typeChatForTest("on my way"));
                context.waitTicks(2);
                context.takeScreenshot("relay-groups-chat");
                context.runOnClient(client -> check(RelayMenuScreen.showingChat("a1")
                        && !RelayMenuScreen.showingChat("b2"), "the open chat is the one not forwarded"));

                // The speaker beside the cog mutes the group, and a second click unmutes it.
                context.getInput().setCursorPos(MUTE_X, MUTE_Y);
                context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
                context.waitTicks(2);
                context.runOnClient(client -> check(TeamLocatorClient.CONFIG.prefs("a1").muted,
                        "the speaker button mutes the group"));
                context.runOnClient(client -> check("Unmute".equals(menu.faceTipForTest()),
                        "the muted speaker's name is pinned above it, got " + menu.faceTipForTest()));
                context.takeScreenshot("relay-groups-chat-muted");
                context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
                context.waitTicks(2);
                context.runOnClient(client -> check(!TeamLocatorClient.CONFIG.prefs("a1").muted,
                        "a second click unmutes it"));
                context.runOnClient(client -> check("Mute".equals(menu.faceTipForTest()),
                        "the speaker's name follows it back, got " + menu.faceTipForTest()));

                // A double click on the chat's title starts renaming the group, for its owner.
                context.getInput().setCursorPos(TITLE_X, TITLE_Y);
                context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
                context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
                context.waitTicks(2);
                context.runOnClient(client -> check("a1".equals(menu.renamingForTest()),
                        "a double click on the title starts renaming, got " + menu.renamingForTest()));
                context.takeScreenshot("relay-groups-renaming");
                context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE);
                context.waitTicks(2);
                context.runOnClient(client -> check(menu.renamingForTest() == null, "Escape stops renaming"));

                // The cog opens the settings, where members are right-clicked.
                context.runOnClient(client -> menu.openSettingsForTest("a1"));
                context.waitTicks(2);
                context.runOnClient(client -> menu.openMemberMenuForTest("a1", "Notch", 300, 227));
                context.waitTicks(2);
                context.runOnClient(client -> check(
                        menu.lastMenuForTest().equals(java.util.List.of("Nickname", "Make Admin",
                                "Transfer Ownership", "Kick")),
                        "a right click on a member opens Nickname, Make Admin, Transfer Ownership, Kick; got "
                                + menu.lastMenuForTest()));
                context.takeScreenshot("relay-groups-right-click");
                context.runOnClient(client -> menu.closeMenuForTest());

                context.runOnClient(client -> menu.openMemberMenuForTest("a1", "Dinnerbone", 330, 200));
                context.waitTicks(2);
                context.takeScreenshot("relay-groups-member-menu");

                // An admin's menu says Remove Admin to the owner.
                context.runOnClient(client -> {
                    menu.closeMenuForTest();
                    Groups.get("a1").admins.add(NOTCH.toString());
                    menu.openMemberMenuForTest("a1", "Notch", 300, 227);
                });
                context.waitTicks(1);
                context.runOnClient(client -> check(menu.lastMenuForTest().contains("Remove Admin"),
                        "an admin's menu takes it back; got " + menu.lastMenuForTest()));
                // And an admin who isn't the owner may kick members, but not the owner or make admins.
                context.runOnClient(client -> {
                    menu.closeMenuForTest();
                    Group raid = Groups.get("b2");
                    raid.admins.add(client.getUser().getProfileId().toString());
                    menu.openMemberMenuForTest("b2", "jeb_", 300, 227);
                });
                context.waitTicks(1);
                context.runOnClient(client -> check(
                        menu.lastMenuForTest().equals(java.util.List.of("Nickname", "Kick")),
                        "an admin may kick a member; got " + menu.lastMenuForTest()));
                context.runOnClient(client -> {
                    menu.closeMenuForTest();
                    menu.openMemberMenuForTest("b2", "Notch", 300, 227);
                });
                context.waitTicks(1);
                context.runOnClient(client -> {
                    check(menu.lastMenuForTest().equals(java.util.List.of("Nickname")),
                            "but not the owner; got " + menu.lastMenuForTest());
                    Groups.get("a1").admins.clear();
                    Groups.get("b2").admins.clear();
                });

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
                context.runOnClient(client -> menu.openInviteForTest("a1"));
                context.waitTicks(1);
                // Typing suggests players seen on the server, never those in the group or invited.
                context.runOnClient(client -> {
                    Group crew = Groups.get("a1");
                    SeenPlayers.add(crew.server, HYPIXEL, "hypixel");
                    SeenPlayers.add(crew.server, UUID.randomUUID(), "Hyena");
                    SeenPlayers.add(crew.server, UUID.randomUUID(), "SillyHyrax");
                    SeenPlayers.add(crew.server, JEB, "jeb_hy");
                    SeenPlayers.add(crew.server, crew.invited.get(0).uuid(), "hyInvited");
                    SeenPlayers.add("9.9.9.9:25565", UUID.randomUUID(), "HyElsewhere");
                });
                context.getInput().typeChars("hy");
                context.waitTicks(40);
                context.runOnClient(client -> check(
                        menu.suggestionsForTest().equals(java.util.List.of("Hyena", "hypixel", "SillyHyrax")),
                        "typing suggests players seen here, best matches first; got " + menu.suggestionsForTest()));
                double guiScale = context.computeOnClient(client -> (double) client.getWindow().getGuiScale());
                int[] list = context.computeOnClient(client -> menu.suggestionsAreaForTest());
                context.getInput().setCursorPos((list[0] + 30) * guiScale, (list[1] + 2 + 18 + 9) * guiScale);
                context.waitTicks(2);
                context.takeScreenshot("relay-groups-invite-suggestions");
                context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
                context.waitTicks(1);
                context.runOnClient(client -> check("hypixel".equals(menu.inviteTextForTest())
                                && menu.suggestionsForTest().isEmpty(),
                        "a click on a suggestion fills it in, got " + menu.inviteTextForTest()));
                context.runOnClient(client -> menu.openInviteForTest("a1"));
                context.getInput().typeChars("hy");
                context.waitTicks(1);
                context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_DOWN);
                context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_RETURN);
                context.waitTicks(1);
                context.runOnClient(client -> check("Hyena".equals(menu.inviteTextForTest()),
                        "Down then Enter fills in the first, got " + menu.inviteTextForTest()));
                context.runOnClient(client -> menu.openInviteForTest("a1"));
                context.getInput().typeChars("Herobrine");
                context.waitTicks(1);
                context.takeScreenshot("relay-groups-invite");
                context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE);
                context.waitTicks(1);
                context.runOnClient(client -> menu.askToLeaveForTest("a1"));
                context.waitTicks(2);
                context.takeScreenshot("relay-groups-leave-confirm");

                // A fresh screen for the settings page, rather than answering the question.
                // A face from the internet is saved, and fetched again on a join once it is days old.
                // Without internet there is nothing saved, and nothing to check.
                long fetched = context.computeOnClient(client -> Skins.savedAtForTest(HYPIXEL));
                System.out.println("Skins: hypixel saved at " + fetched);
                if (fetched != 0) {
                    long week = 7 * 24 * 60 * 60 * 1000L;
                    context.runOnClient(client -> {
                        Skins.of(client, HYPIXEL);
                        Skins.joinedServer();
                        Skins.of(client, HYPIXEL);
                    });
                    context.waitTicks(20);
                    context.runOnClient(client -> {
                        check(Skins.savedAtForTest(HYPIXEL) == fetched, "a fresh face is not fetched again");
                        Skins.ageForTest(HYPIXEL, week);
                        Skins.joinedServer();
                        Skins.of(client, HYPIXEL);
                    });
                    context.waitFor(client -> Skins.savedAtForTest(HYPIXEL) >= fetched, 200);
                }

                RelayMenuScreen settings = context.computeOnClient(client -> RelayMenuScreen.inGame());
                context.setScreen(() -> settings);
                context.waitTicks(2);
                context.runOnClient(client -> settings.openSettingsForTest("a1"));
                context.waitTicks(2);
                context.takeScreenshot("relay-groups-settings");
                // The red Cancel on an invited player's row takes the invite back.
                context.getInput().setCursorPos(CANCEL_X, CANCEL_Y);
                context.waitTicks(2);
                context.takeScreenshot("relay-groups-cancel-hovered");
                context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
                context.waitTicks(2);
                context.runOnClient(client -> check("group-uninvite".equals(Groups.lastRequestForTest()),
                        "a click on Cancel withdraws the invite, got " + Groups.lastRequestForTest()));
                context.runOnClient(client -> check(!RelayMenuScreen.showingChat("a1"),
                        "the settings page is not the chat, so its lines are forwarded"));
                context.runOnClient(client -> settings.openSettingsForTest("b2"));
                context.waitTicks(2);
                context.takeScreenshot("relay-groups-settings-not-owner");

                context.runOnClient(client -> {
                    var crowd = new java.util.ArrayList<Group.Member>();
                    for (String name : java.util.List.of("Dinnerbone", "Alex", "Steve", "Grumm")) {
                        crowd.add(member(UUID.randomUUID(), name));
                    }
                    Groups.inviteForTest(new Groups.Invite("h7", "Miners", "Test Server",
                            TeamConfig.currentRelayScope(), "Notch", NOTCH.toString(), true, crowd));
                    settings.openTabForTest(RelayMenuScreen.Tab.INVITES);
                });
                context.waitTicks(2);
                context.takeScreenshot("relay-groups-invites");
                // Other servers' invites are behind the separator, their address shown on hover.
                context.getInput().setCursorPos(ELSEWHERE_X, ELSEWHERE_Y);
                context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
                context.waitTicks(2);
                context.takeScreenshot("relay-groups-invites-elsewhere");
                context.getInput().setCursorPos(420, 191);
                context.waitTicks(2);
                context.runOnClient(client -> check(settings.faceTipForTest() != null
                        && settings.faceTipForTest().startsWith("5.6.7.8"),
                        "hovering another server's invite shows its address, got " + settings.faceTipForTest()));
                context.waitTicks(2);
                context.takeScreenshot("relay-groups-invites-address");

                context.setScreen(() -> null);
                context.waitTicks(1);

                // @name: blue, a ping for the player it names, and Mentions Only forwards just those.
                context.runOnClient(client -> {
                    UUID self = client.getUser().getProfileId();
                    String me = client.getUser().getName();
                    Groups.putForTest(group("m5", "Mention Test", TeamConfig.currentRelayScope(), "Test Server",
                            NOTCH, false, member(self, me), member(NOTCH, "Notch")), Set.of(self, NOTCH));
                    var config = TeamLocatorClient.CONFIG;
                    int pings = Mentions.pingsForTest();
                    config.chatForwarding = TeamConfig.ChatForwarding.ENABLED;
                    Groups.receiveForTest(Groups.get("m5"), NOTCH, "Notch", "plain hello all");
                    Groups.receiveForTest(Groups.get("m5"), NOTCH, "Notch", "@" + me.toUpperCase() + " look here");
                    check(Mentions.pingsForTest() == pings + 1, "a message that @s this player pings once");
                    check(chatHas("plain hello all"), "Enabled forwards every message");
                    config.chatForwarding = TeamConfig.ChatForwarding.MENTIONS_ONLY;
                    Groups.receiveForTest(Groups.get("m5"), NOTCH, "Notch", "unmentioned line");
                    Groups.receiveForTest(Groups.get("m5"), NOTCH, "Notch", "hey @" + me + " over here");
                    check(!chatHas("unmentioned line") && chatHas("over here"),
                            "Mentions Only forwards just the messages that @ this player");
                    Groups.receiveForTest(Groups.get("m5"), self, me, "talking about @" + me);
                    check(Mentions.pingsForTest() == pings + 2, "only others' mentions ping, got "
                            + (Mentions.pingsForTest() - pings));
                    config.chatForwarding = TeamConfig.ChatForwarding.DISABLED;
                    Groups.receiveForTest(Groups.get("m5"), NOTCH, "Notch", "silent @" + me);
                    check(!chatHas("silent @") && Mentions.pingsForTest() == pings + 2,
                            "Disabled forwards nothing and so pings nothing");
                    config.chatForwarding = TeamConfig.ChatForwarding.ENABLED;
                    dev.spog.teamlocator.client.RelayChatMessages.show(client, UUID.randomUUID(), "outsider @" + me,
                            java.util.List.of());
                    check(Mentions.pingsForTest() == pings + 2, "relay chat from someone in no group with this "
                            + "player does not ping");
                    dev.spog.teamlocator.client.RelayChatMessages.show(client, NOTCH, "member @" + me,
                            java.util.List.of());
                    check(Mentions.pingsForTest() == pings + 3, "relay chat from a group member pings");
                    var blue = Mentions.styled("hi @Notch, @Herobrine and a@b.c",
                            net.minecraft.network.chat.Style.EMPTY, Mentions.names(Groups.get("m5")));
                    java.util.List<String> blueParts = new ArrayList<>();
                    blue.visit((style, part) -> {
                        if (style.getColor() != null) {
                            blueParts.add(part);
                        }
                        return java.util.Optional.empty();
                    }, net.minecraft.network.chat.Style.EMPTY);
                    check(blueParts.equals(java.util.List.of("@Notch")),
                            "only a member's @name is coloured, not an outsider's or an email address; got " + blueParts);
                });
                context.waitTicks(2);
                context.takeScreenshot("relay-groups-mentions");
                // A shared waypoint reads the same for its sharer and for a member who gets it.
                context.runOnClient(client -> {
                    UUID self = client.getUser().getProfileId();
                    UUID mate = UUID.randomUUID();
                    Groups.putForTest(group("w1", "Miners", TeamConfig.currentRelayScope(), "Test Server", self,
                            true, member(self, client.getUser().getName()), member(mate, "Mate")), Set.of(self));
                    client.gui.hud.getChat().clearMessages(false);
                    TeamConfig config = TeamLocatorClient.CONFIG;
                    config.chatForwarding = TeamConfig.ChatForwarding.ENABLED;
                    config.defaultGroupChat = TeamConfig.DefaultGroupChat.LAST_SENT;
                    config.recentGroupsSent = new ArrayList<>(java.util.List.of("w1"));
                    config.recentGroupsReceived = new ArrayList<>(java.util.List.of("a1"));
                    dev.spog.teamlocator.client.RelayChatMessages.showWaypoint(mate, "Base", 120, 64, -340, "minecraft:overworld");
                    check(chatHas("[Miners] Waypoint: Base @ 120, 64, -340 [Add]"),
                            "a member's waypoint is headed by the group they share");
                    dev.spog.teamlocator.client.RelayChatMessages.showWaypoint(self, "Mine", 1, 2, 3, "minecraft:overworld");
                    check(chatHas("[Miners] Waypoint: Mine @ 1, 2, 3 [Add]"),
                            "the sharer sees the same line, under the group last sent to");
                    config.defaultGroupChat = TeamConfig.DefaultGroupChat.LAST_RECEIVED;
                    dev.spog.teamlocator.client.RelayChatMessages.showWaypoint(self, "Camp", 7, 8, 9, "minecraft:overworld");
                    check(chatHas("[Base Crew] Waypoint: Camp @"), "or the group last received from, when set so");
                    config.chatForwarding = TeamConfig.ChatForwarding.DISABLED;
                    dev.spog.teamlocator.client.RelayChatMessages.showWaypoint(mate, "Off", 1, 1, 1, "minecraft:overworld");
                    dev.spog.teamlocator.client.RelayChatMessages.showWaypoint(self, "OffMine", 1, 1, 1, "minecraft:overworld");
                    config.chatForwarding = TeamConfig.ChatForwarding.MENTIONS_ONLY;
                    dev.spog.teamlocator.client.RelayChatMessages.showWaypoint(mate, "Quiet", 1, 1, 1, "minecraft:overworld");
                    check(!chatHas("Waypoint: Off") && !chatHas("Waypoint: Quiet"),
                            "Chat Forwarding off or Mentions Only keeps group waypoints out of chat");
                    dev.spog.teamlocator.client.RelayChatMessages.showWaypoint(UUID.randomUUID(), "Far", 4, 5, 6, "minecraft:overworld");
                    check(chatHas("[Relay Chat] Waypoint: Far @ 4, 5, 6 [Add]"),
                            "with no group in common it stays relay chat, which the group setting leaves alone");
                    config.chatForwarding = TeamConfig.ChatForwarding.ENABLED;
                    config.defaultGroupChat = TeamConfig.DefaultGroupChat.LAST_SENT;
                });
                context.waitTicks(2);
                context.takeScreenshot("relay-groups-waypoint");
                blockingAndJoining(context);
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
                if (child instanceof Button button && button.getMessage().getString().equals("Groups")) {
                    found = true;
                }
            }
            check(found, "the multiplayer screen has a Groups button");
        });
        context.takeScreenshot("relay-groups-multiplayer-button");
        // Clicked and closed again, the button must not stay lit as if still focused.
        Button groups = context.computeOnClient(client -> multiplayer.children().stream()
                .filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> b.getMessage().getString().equals("Groups")).findFirst().orElseThrow());
        double scale = context.computeOnClient(client -> client.getWindow().getGuiScale());
        context.getInput().setCursorPos((groups.getX() + 5) * scale, (groups.getY() + 5) * scale);
        context.waitTicks(2);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(3);
        context.runOnClient(client -> check(client.gui.screen() instanceof RelayMenuScreen,
                "the Groups button opens the menu"));
        context.getInput().pressKey(InputConstants.KEY_ESCAPE);
        context.getInput().setCursorPos(0, 0);
        context.waitTicks(3);
        context.runOnClient(client -> check(client.gui.screen() == multiplayer && !groups.isFocused()
                        && !groups.isHoveredOrFocused(),
                "the Groups button is not left highlighted after the menu closes"));
        context.runOnClient(client -> TeamLocatorClient.CONFIG.groupsButtonPosition = TeamConfig.ButtonCorner.BOTTOM_LEFT);
        JoinMultiplayerScreen moved = context.computeOnClient(client -> new JoinMultiplayerScreen(new TitleScreen()));
        context.setScreen(() -> moved);
        context.waitTicks(3);
        context.runOnClient(client -> {
            boolean found = false;
            for (var child : new ArrayList<>(moved.children())) {
                if (child instanceof Button button && button.getMessage().getString().equals("Groups")) {
                    found = button.getX() == 6 && button.getY() == moved.height - 26;
                }
            }
            check(found, "the Groups button moves to the corner the config picks");
            moved.resize(moved.width - 40, moved.height - 20);
            moved.resize(moved.width + 40, moved.height + 20);
            int buttons = 0;
            for (var child : new ArrayList<>(moved.children())) {
                if (child instanceof Button button && button.getMessage().getString().equals("Groups")) {
                    buttons++;
                    found = button.getX() == 6 && button.getY() == moved.height - 26;
                }
            }
            check(buttons == 1 && found, "resizing moves the one Groups button instead of adding another");
            TeamLocatorClient.CONFIG.groupsButtonPosition = TeamConfig.ButtonCorner.BOTTOM_RIGHT;
        });
        context.takeScreenshot("relay-groups-multiplayer-button-moved");
        RelayMenuScreen everywhere = context.computeOnClient(client ->
                new RelayMenuScreen(multiplayer, TeamLocatorClient.CONFIG, true, RelayMenuScreen.Tab.GROUPS));
        context.setScreen(() -> everywhere);
        context.waitTicks(3);
        context.takeScreenshot("relay-groups-every-server");
        context.runOnClient(client -> Groups.clearForTest());
        context.setScreen(() -> null);
    }

    /**
     * Relay chat staying with its own server, a mute synced between groups, blocked players, and
     * the questions asked before joining.
     */
    private static void blockingAndJoining(ClientGameTestContext context) {
        context.runOnClient(client -> {
            TeamConfig config = TeamLocatorClient.CONFIG;
            UUID self = client.getUser().getProfileId();
            String me = client.getUser().getName();
            String scope = TeamConfig.currentRelayScope();
            Groups.clearForTest();
            config.groupPrefs.clear();
            config.blocked.clear();
            config.shareWarningDismissed = false;
            config.chatForwarding = TeamConfig.ChatForwarding.ENABLED;
            Groups.putForTest(group("s1", "Smiths", scope, "Test Server", self, true,
                    member(self, me), member(NOTCH, "Notch"), member(JEB, "jeb_")), Set.of(self));
            Groups.putForTest(group("s2", "Scouts", scope, "Test Server", self, true,
                    member(self, me), member(JEB, "jeb_")), Set.of(self));
            Groups.putForTest(group("s3", "Elsewhere", "5.6.7.8:25565", "Example SMP", ALEX, true,
                    member(self, me), member(ALEX, "Alex")), Set.of());

            client.gui.hud.getChat().clearMessages(false);
            Groups.receiveForTest(Groups.get("s3"), ALEX, "Alex", "from another server");
            Groups.receiveForTest(Groups.get("s1"), JEB, "jeb_", "from this server");
            check(!chatHas("from another server") && chatHas("from this server"),
                    "only this server's groups reach the game's chat");

            config.recentGroupsSent = new ArrayList<>(java.util.List.of("s1", "s3"));
            check("s1".equals(config.defaultGroupId()),
                    "the chat prefix never picks another server's group, got " + config.defaultGroupId());
            Group rotated = group("s9", "Rotated", "9.9.9.9:25565", "Test Server", self, true);
            check(!Groups.isHere(rotated), "another IP is another server");
            String typedHere = config.serverAddresses.put(scope, "play.example");
            config.serverAddresses.put("9.9.9.9:25565", "play.example");
            check(Groups.isHere(rotated), "unless both are the address the player typed");
            config.serverAddresses.remove("9.9.9.9:25565");
            if (typedHere == null) {
                config.serverAddresses.remove(scope);
            } else {
                config.serverAddresses.put(scope, typedHere);
            }

            config.permissionSync = TeamConfig.PermissionSync.DISABLED;
            config.toggleMemberMuted(Groups.get("s1"), JEB.toString());
            check(!config.mutedPingSet().contains(JEB), "muted in one group only, still heard");
            config.permissionSync = TeamConfig.PermissionSync.GROUPS;
            check(config.mutedPingSet().contains(JEB), "synced, the mute counts in the server's other groups");
            config.toggleMemberMuted(Groups.get("s2"), JEB.toString());
            check(!config.mutedPingSet().contains(JEB), "and is switched off in all of them from any one");
            config.permissionSync = TeamConfig.PermissionSync.DISABLED;

            config.block(NOTCH, "Notch");
            Groups.receiveForTest(Groups.get("s1"), NOTCH, "Notch", "blocked words");
            check(!chatHas("blocked words"), "a blocked player's message is not forwarded");
            check(JoinChecks.blockedIn(config, new Groups.Invite("s5", "Old", "Test Server", scope, "Notch",
                    NOTCH.toString())).equals(java.util.List.of("Notch")),
                    "a blocked owner is noticed even when the relay lists no members");
            Groups.chatForTest(Groups.get("s1"), NOTCH, "Notch", "also blocked");
            Groups.chatForTest(Groups.get("s1"), JEB, "jeb_", "still here");
        });
        RelayMenuScreen menu = context.computeOnClient(client -> RelayMenuScreen.inGame());
        context.setScreen(() -> menu);
        context.waitTicks(3);
        context.runOnClient(client -> {
            TeamLocatorClient.CONFIG.blocked.clear();
            menu.openTabForTest(RelayMenuScreen.Tab.BLOCKED);
        });
        context.waitTicks(3);
        context.takeScreenshot("relay-blocked-none");
        context.runOnClient(client -> {
            TeamLocatorClient.CONFIG.block(NOTCH, "Notch");
            Groups.inviteForTest(new Groups.Invite("s6", "Unwanted", "Test Server", "1.2.3.4:25565", "Notch",
                    NOTCH.toString()));
            check(Groups.invites().isEmpty(), "a blocked player's invite is not shown");
            TeamLocatorClient.CONFIG.unblock(NOTCH);
            check(Groups.invites().size() == 1, "and is back once they are unblocked");
            Groups.answer(Groups.invites().get(0), false);
            TeamLocatorClient.CONFIG.block(NOTCH, "Notch");
        });
        context.runOnClient(client -> menu.openTabForTest(RelayMenuScreen.Tab.GROUPS));
        context.waitTicks(2);
        context.runOnClient(client -> menu.openChatForTest("s1"));
        context.waitTicks(3);
        context.takeScreenshot("relay-blocked-chat");

        context.runOnClient(client -> {
            SeenPlayers.add(TeamConfig.currentRelayScope(), GRUMM, "Grumm");
            menu.openTabForTest(RelayMenuScreen.Tab.BLOCKED);
        });
        context.waitTicks(3);
        context.runOnClient(client -> menu.openBlockForTest());
        context.waitTicks(3);
        context.getInput().typeChars("gru");
        context.waitTicks(3);
        context.runOnClient(client -> check(menu.suggestionsForTest().equals(java.util.List.of("Grumm")),
                "Block suggests players seen here, got " + menu.suggestionsForTest()));
        context.takeScreenshot("relay-blocked-suggest");
        context.getInput().pressKey(InputConstants.KEY_TAB);
        context.getInput().pressKey(InputConstants.KEY_RETURN);
        context.waitTicks(3);
        context.runOnClient(client -> check(TeamLocatorClient.CONFIG.isBlocked(GRUMM), "Block adds them"));
        context.takeScreenshot("relay-blocked-tab");

        Groups.Invite invite = new Groups.Invite("s4", "Builders", "Test Server", "1.2.3.4:25565", "Dinnerbone",
                DINNERBONE.toString(), true, java.util.List.of(member(NOTCH, "Notch"), member(GRUMM, "Grumm")));
        context.runOnClient(client -> {
            TeamConfig config = TeamLocatorClient.CONFIG;
            config.globalShareEnabled = true;
            config.shareArmor = true;
            config.shareHealth = true;
            Groups.inviteForTest(invite);
            menu.openTabForTest(RelayMenuScreen.Tab.INVITES);
            menu.askToJoin(invite, () -> Groups.answer(invite, true), () -> { });
        });
        context.waitTicks(3);
        context.runOnClient(client -> check(menu.askTextForTest().contains("Notch and Grumm"),
                "the question names the blocked players, got " + menu.askTextForTest()));
        context.takeScreenshot("relay-join-blocked");
        click(context, menu, 0);
        context.runOnClient(client -> check(menu.askForTest() == null && Groups.invites().size() == 1,
                "Abort leaves the invite waiting"));

        context.runOnClient(client -> menu.askToJoin(invite, () -> Groups.answer(invite, true), () -> { }));
        context.waitTicks(3);
        click(context, menu, 1);
        context.runOnClient(client -> check(menu.askTextForTest() != null
                        && menu.askTextForTest().contains("Location, Armor Durability and Health"),
                "then says what joining shares, got " + menu.askTextForTest()));
        context.takeScreenshot("relay-join-sharing");
        context.getInput().pressKey(InputConstants.KEY_RETURN);
        context.waitTicks(2);
        context.runOnClient(client -> check(menu.askForTest() != null, "Enter does not join"));
        click(context, menu, 2);
        context.takeScreenshot("relay-join-sharing-ticked");
        click(context, menu, 1);
        context.runOnClient(client -> {
            check(menu.askForTest() == null && Groups.invites().isEmpty()
                    && "group-answer".equals(Groups.lastRequestForTest()), "Join takes the invite");
            check(TeamLocatorClient.CONFIG.shareWarningDismissed, "and the box keeps it from asking again");
            TeamLocatorClient.CONFIG.blocked.clear();
            boolean[] joined = {false};
            menu.askToJoin(invite, () -> joined[0] = true, () -> { });
            check(joined[0] && menu.askForTest() == null, "nothing left to ask, so it joins");
            TeamLocatorClient.CONFIG.shareWarningDismissed = false;
            TeamLocatorClient.CONFIG.save();
        });
        context.setScreen(() -> null);
    }

    /** Clicks the open question's Abort (0), Join (1) or box (2); at GUI scale 1. */
    private static void click(ClientGameTestContext context, RelayMenuScreen menu, int which) {
        int[] at = context.computeOnClient(client -> menu.askForTest()[which]);
        context.getInput().setCursorPos((at[0] + at[2]) / 2.0, (at[1] + at[3]) / 2.0);
        // Long enough apart that the game does not take it for a double click.
        context.waitTicks(10);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTicks(3);
        context.getInput().setCursorPos(0, 0);
    }

    /** Whether a line in the chat HUD contains {@code text}. */
    private static boolean chatHas(String text) {
        try {
            Object chat = net.minecraft.client.Minecraft.getInstance().gui.hud.getChat();
            for (var field : chat.getClass().getDeclaredFields()) {
                if (!java.util.List.class.isAssignableFrom(field.getType())) {
                    continue;
                }
                field.setAccessible(true);
                for (Object line : (java.util.List<?>) field.get(chat)) {
                    var content = line.getClass().getMethod("content");
                    if (content.invoke(line) instanceof net.minecraft.network.chat.Component c
                            && c.getString().contains(text)) {
                        return true;
                    }
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
        return false;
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
