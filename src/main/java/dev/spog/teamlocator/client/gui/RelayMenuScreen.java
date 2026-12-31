package dev.spog.teamlocator.client.gui;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import dev.spog.spore.ui.screen.Glide;
import dev.spog.spore.ui.screen.SporeConfigScreen;
import dev.spog.spore.ui.screen.SporeTab;
import dev.spog.spore.ui.screen.Tooltips;
import dev.spog.spore.ui.screen.Zone;
import dev.spog.spore.ui.theme.SporeDraw;
import dev.spog.spore.ui.theme.SporeTheme;
import dev.spog.spore.ui.widget.SporeTextBox;
import dev.spog.teamlocator.TeamLocatorConstants;
import dev.spog.teamlocator.client.JoinChecks;
import dev.spog.teamlocator.client.RelayLang;
import dev.spog.teamlocator.client.SeenPlayers;
import dev.spog.teamlocator.client.TeamLocatorClient;
import dev.spog.teamlocator.client.config.TeamConfig;
import dev.spog.teamlocator.client.trust.TrustEntry;
import dev.spog.teamlocator.client.groups.Group;
import dev.spog.teamlocator.client.groups.Groups;
import dev.spog.teamlocator.client.net.NameLookup;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * The Relay menu: the player's groups and the invites waiting for them, in a popup over the game.
 *
 * <p>Opened in game from its keybind, where the Groups tab shows the groups of the server being
 * played on, with a box to start a new one; and from the multiplayer screen, where it shows every
 * group the player is in, under a heading per server.
 *
 * <p>Each group is a row: its name, its members' faces, and how many of them are on its server
 * now. Clicking a row opens the group's chat, with a cog to its settings, where each member has
 * Mute and Sharing switches and a right click gives a nickname, hands the group on, or kicks. A
 * double click on the chat's title renames the group, for its owner.
 */
@Environment(EnvType.CLIENT)
public class RelayMenuScreen extends SporeConfigScreen<RelayMenuScreen.Tab> {
    public enum Tab implements SporeTab {
        GROUPS("relay.menu.tab.groups"),
        INVITES("relay.menu.tab.invites"),
        BLOCKED("relay.menu.tab.blocked");

        private final String key;

        Tab(String key) {
            this.key = key;
        }

        @Override
        public String title() {
            String title = RelayLang.text(key).getString();
            int open = this == INVITES ? Groups.invites().size() : 0;
            return open > 0 ? title + " (" + open + ")" : title;
        }
    }

    private static final int POPUP_WIDTH = 460;
    private static final int POPUP_HEIGHT = 396;

    /** A group's row in the list, and the gap between rows. */
    private static final int ROW_H = 28;
    private static final int ROW_GAP = 6;
    /** A face in a group's row, and the space after it. */
    private static final int FACE = 14;
    private static final int FACE_GAP = 3;
    /** Laid over an offline member's face, so who is on stands out. */
    private static final int OFFLINE_SHADE = 0xB0353B44;
    /** The padding inside the chat window, and the face or icon each message starts with. */
    private static final int CHAT_PAD = 6;
    private static final int CHAT_HEAD = 8;
    private static final int ICON = 9;
    private static final Identifier ICON_JOINED =
            Identifier.fromNamespaceAndPath(TeamLocatorConstants.MOD_ID, "textures/member_joined.png");
    private static final Identifier ICON_INVITED =
            Identifier.fromNamespaceAndPath(TeamLocatorConstants.MOD_ID, "textures/member_invited.png");
    private static final Identifier ICON_LEFT =
            Identifier.fromNamespaceAndPath(TeamLocatorConstants.MOD_ID, "textures/member_left.png");
    /** The dark box the cards sit in: its fill, and how far the cards sit inside its edge. */
    private static final int CARDS_BOX_FILL = 0xFF0B0F14;
    private static final int CARDS_BOX_PAD = 8;
    /**
     * A card's fill: the theme's translucent card fill as it looked over the panel, made solid so
     * the dark box behind does not darken it.
     */
    private static final int CARD_FILL = 0xFF13181F;
    private static final int ONLINE_DOT = 0xFF55E05A;
    /** Nobody online, or this member offline: a true red, not the pale red of danger text. */
    private static final int OFFLINE_DOT = 0xFFFF3B3B;
    /** The cross on a decline button: as strong a red as the online dot is a green. */
    private static final int MARK_RED = 0xFFE5484D;
    private static final Identifier COG =
            Identifier.fromNamespaceAndPath(TeamLocatorConstants.MOD_ID, "textures/cog.png");
    private static final int COG_SIZE = 16;
    /** The chat header's square buttons, the cog and the mute switch, and the speaker icons. */
    private static final int SQUARE = SporeTheme.CONTROL_H;
    private static final Identifier SOUND_ON =
            Identifier.fromNamespaceAndPath(TeamLocatorConstants.MOD_ID, "textures/sound_on.png");
    private static final Identifier SOUND_OFF =
            Identifier.fromNamespaceAndPath(TeamLocatorConstants.MOD_ID, "textures/sound_off.png");
    /** The person in front of a group's member count. */
    private static final Identifier MEMBERS =
            Identifier.fromNamespaceAndPath(TeamLocatorConstants.MOD_ID, "textures/members.png");
    /** Vanilla's tick and cross from the social screen's invites, as white silhouettes. */
    private static final Identifier ACCEPT =
            Identifier.fromNamespaceAndPath(TeamLocatorConstants.MOD_ID, "textures/mark_accept.png");
    private static final Identifier REJECT =
            Identifier.fromNamespaceAndPath(TeamLocatorConstants.MOD_ID, "textures/mark_reject.png");
    private static final int MARK = 18;
    private static final Identifier LEAVE =
            Identifier.fromNamespaceAndPath(TeamLocatorConstants.MOD_ID, "textures/leave.png");
    private static final Identifier INVITE =
            Identifier.fromNamespaceAndPath(TeamLocatorConstants.MOD_ID, "textures/invite.png");
    private static final Identifier BACK =
            Identifier.fromNamespaceAndPath(TeamLocatorConstants.MOD_ID, "textures/back.png");

    private final TeamConfig config;
    /** Opened from the multiplayer screen: every group, under its server, and no new ones. */
    private final boolean everyServer;
    /** The height of the separator that opens the other servers' groups: a line of text. */
    private static final int ELSEWHERE_H = 9;
    /** Whether the in-game Groups tab's dropdown of other servers' groups is open. */
    private boolean showElsewhere;
    private final SporeTextBox createName;
    private final SporeTextBox inviteName;
    private final SporeTextBox renameBox;
    private final SporeTextBox nickBox;
    private final SporeTextBox chatBox;
    private final SporeTextBox blockName;

    /** The group whose chat is showing, or null for the list. */
    private String chatFor;
    /** How far the chat is scrolled back from its newest line, in pixels. */
    private int chatScroll;
    /** The chat as drawn, gliding after {@link #chatScroll}. */
    private final Glide chatGlide = new Glide();
    /** The Groups page that was showing at the last tab change, for it to slide away as. */
    private String leftSettings;
    private String leftChat;
    /** The chat window, for the scroll wheel, and how far back it can go. */
    private int[] chatArea;
    private int chatMax;
    /** Whether the invites to other servers' groups are shown under this server's. */
    private boolean showElsewhereInvites;

    /**
     * The face or icon button under the pointer this frame, for its name pinned above it: the
     * name, its middle and its top.
     */
    private record FaceTip(String name, int x, int top) {
    }

    private FaceTip faceTip;

    /** The group whose settings page is showing, or null for the cards. */
    private String settingsFor;
    /** The group whose name is being edited, or null. */
    private String renaming;
    /** The member being given a nickname, and the group whose row it is in; or null. */
    private String nicknaming;
    private String nicknamingIn;

    /** What a right click or a double click does where, rebuilt each frame; latest drawn wins. */
    private record Hit(int left, int top, int right, int bottom, Runnable onRight, Runnable onDouble) {
        boolean contains(double x, double y) {
            return x >= left && x < right && y >= top && y < bottom;
        }
    }

    private final List<Hit> hits = new ArrayList<>();


    public RelayMenuScreen(Screen parent, TeamConfig config, boolean everyServer, Tab initial) {
        super(parent, RelayLang.text("relay.menu.title"), Tab.values(), initial);
        this.config = config;
        this.everyServer = everyServer;
        var font = Minecraft.getInstance().font;
        createName = new SporeTextBox(font, 130, RelayLang.text("relay.groups.new.hint"), v -> {
        });
        createName.setMaxLength(24);
        createName.setHint(RelayLang.text("relay.groups.new.hint"));
        blockName = new SporeTextBox(font, 130, RelayLang.text("relay.blocked.add"), this::suggestBlock);
        blockName.setMaxLength(16);
        blockName.setHint(RelayLang.text("relay.config.add_player"));
        inviteName = new SporeTextBox(font, 130, RelayLang.text("relay.groups.invite"), this::suggest);
        inviteName.setMaxLength(16);
        inviteName.setHint(RelayLang.text("relay.config.add_player"));
        renameBox = new SporeTextBox(font, 120, RelayLang.text("relay.groups.rename"), v -> {
        });
        renameBox.setMaxLength(24);
        nickBox = new SporeTextBox(font, 120, RelayLang.text("relay.groups.menu.nickname"), v -> {
        });
        nickBox.setMaxLength(24);
        chatBox = new SporeTextBox(font, 200, RelayLang.text("relay.groups.chat.hint"), v -> {
        });
        chatBox.setMaxLength(256);
        chatBox.setHint(RelayLang.text("relay.groups.chat.hint"));
    }

    /** The in-game popup, opened by the keybind. */
    public static RelayMenuScreen inGame() {
        return new RelayMenuScreen(null, TeamLocatorClient.CONFIG, false, Tab.GROUPS);
    }

    @Override
    protected void init() {
        super.init();
        register(createName);
        register(inviteName);
        register(renameBox);
        register(nickBox);
        register(chatBox);
        register(blockName);
    }

    @Override
    protected int maxPanelWidth() {
        return everyServer ? Integer.MAX_VALUE : POPUP_WIDTH;
    }

    @Override
    protected int maxPanelHeight() {
        return everyServer ? Integer.MAX_VALUE : POPUP_HEIGHT;
    }

    /** From the multiplayer screen, as see-through as any Spore menu; in game, only slightly. */
    @Override
    protected int panelFill() {
        return everyServer ? super.panelFill() : 0xE612171E;
    }

    /** The dark box the cards and the chat sit in. */
    private int boxFill() {
        return everyServer ? 0x500B0F14 : 0xE60B0F14;
    }

    private int cardFill() {
        return everyServer ? SporeTheme.CARD_FILL : 0xE613181F;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** Whether the dropdown of other servers' groups is open, for the client gametest. */
    public boolean showElsewhereForTest() {
        return showElsewhere;
    }

    /** Switches tabs from outside the screen, for the client gametest. */
    public void openTabForTest(Tab tab) {
        setActiveTab(tab);
    }

    /** Shows a group's settings page, for the client gametest. */
    public void openSettingsForTest(String group) {
        settingsFor = group;
    }

    /** Whether a Relay menu is open on {@code group}'s chat, which then needs no copy in the game's chat. */
    public static boolean showingChat(String group) {
        return Minecraft.getInstance().gui.screen() instanceof RelayMenuScreen menu && menu.activeTab() == Tab.GROUPS
                && group.equals(menu.chatFor) && menu.settingsFor == null;
    }

    /** Shows a group's chat, for the client gametest. */
    public void openChatForTest(String group) {
        openChat(Groups.get(group));
    }

    /** The tab showing, for the client gametest. */
    public Tab tabForTest() {
        return activeTab();
    }

    /** The group whose chat is showing, or null, for the client gametest. */
    public String chatForForTest() {
        return chatFor;
    }

    /** The name of the face under the pointer, or null, for the client gametest. */
    public String faceTipForTest() {
        return faceTip != null ? faceTip.name() : null;
    }

    /** Types into the chat box, for the client gametest. */
    public void typeChatForTest(String text) {
        chatBox.setValue(text);
        setFocused(chatBox.widget());
    }

    /** The group whose name is being edited, or null, for the client gametest. */
    public String renamingForTest() {
        return renaming;
    }

    /** The member being nicknamed, or null, for the client gametest. */
    public String nicknamingForTest() {
        return nicknaming;
    }

    /** The lines of the last right-click menu opened, for the client gametest. */
    public List<String> lastMenuForTest() {
        return lastMenu;
    }

    /** Closes an open right-click menu, for the client gametest. */
    public void closeMenuForTest() {
        closeMenu();
    }

    /** Opens a member's right-click menu at this point, for the client gametest. */
    public void openMemberMenuForTest(String group, String member, int x, int y) {
        Group g = Groups.get(group);
        menuX = x;
        menuY = y;
        for (Group.Member m : g.members) {
            if (member.equals(m.name)) {
                openMemberMenu(g, m, g.ownedBy(Groups.self()));
            }
        }
    }

    /** Asks to leave a group, for the client gametest, which screenshots the question. */
    public void askToLeaveForTest(String group) {
        askToLeave(Groups.get(group));
    }

    private static Group find(String id) {
        return id != null ? Groups.get(id) : null;
    }

    @Override
    protected void onTabChanged(Tab tab) {
        leftSettings = settingsFor;
        leftChat = chatFor;
        settingsFor = null;
        chatFor = null;
        renaming = null;
        nicknaming = null;
    }

    /** The pages slide across on a tab change, as the config's do. */
    @Override
    protected boolean slidesBetweenTabs() {
        return true;
    }

    @Override
    protected void drawTab(Body body, Tab tab) {
        hits.clear();
        chatArea = null;
        faceTip = null;
        switch (tab) {
            case INVITES -> drawInvites(body);
            case BLOCKED -> drawBlocked(body);
            case GROUPS -> {
                // Drawn while another tab is open, this is the page sliding away: the one that
                // was showing, though changing tab has since closed it.
                boolean leaving = activeTab() != Tab.GROUPS;
                Group open = find(leaving ? leftSettings : settingsFor);
                Group chat = find(leaving ? leftChat : chatFor);
                if (open != null) {
                    drawSettings(body, open);
                } else if (chat != null) {
                    settingsFor = null;
                    drawChat(body, chat);
                } else {
                    settingsFor = null;
                    chatFor = null;
                    drawGroups(body);
                }
            }
        }
    }

    // ------------------------------------------------------------ the cards

    private void drawGroups(Body body) {
        // How far the page is scrolled: the body starts CARD_PADDING below the view's top when
        // it is not, and this is the first thing on the page.
        int scroll = body.viewTop() + SporeTheme.CARD_PADDING - body.y();

        if (everyServer) {
            Map<String, List<Group>> byServer = Groups.byServer();
            if (byServer.isEmpty()) {
                body.section(RelayLang.text("relay.groups.section"));
                drawCards(body, List.of(), scroll, RelayLang.text("relay.groups.none_anywhere"));
                return;
            }
            byServer.values().forEach(groups -> drawServer(body, groups, true));
            return;
        }

        String scope = TeamConfig.currentRelayScope();
        body.section(RelayLang.text("relay.groups.section.here"));
        if (scope == null || "singleplayer".equals(scope)) {
            body.label(RelayLang.text("relay.groups.no_server"));
            return;
        }
        drawCreateButton(body);
        List<Group> here = Groups.here();
        Component none = RelayLang.text("relay.groups.none_here");
        Map<String, List<Group>> elsewhere = Groups.byServer();
        elsewhere.values().forEach(groups -> groups.removeAll(here));
        elsewhere.values().removeIf(List::isEmpty);
        if (elsewhere.isEmpty()) {
            drawCards(body, here, scroll, none);
        } else if (showElsewhere) {
            // Open, this server's box is only as tall as its cards and the page scrolls on.
            drawCards(body, here, -1, none);
            drawGroupsBar(body, elsewhere);
            body.advance(ELSEWHERE_H + 8);
            // The separator just drawn stands in for the line above the first server's name.
            boolean ruled = false;
            for (List<Group> groups : elsewhere.values()) {
                drawServer(body, groups, ruled);
                ruled = true;
            }
        } else {
            // Shut, this server's box fills the view down to the bar, which ends the page.
            boolean fills = drawCards(body, here, scroll, none, 10 + ELSEWHERE_H);
            drawGroupsBar(body, elsewhere);
            body.advance(ELSEWHERE_H + (fills ? 0 : 6) - SporeTheme.CARD_PADDING);
        }
    }

    /**
     * One server's groups under its name, as the group's owner had it, over its address; with the
     * usual line above the name if {@code ruled}.
     */
    private void drawServer(Body body, List<Group> groups, boolean ruled) {
        Group first = groups.get(0);
        String address = first.serverHeading();
        String title = first.label != null && !first.label.isBlank() ? first.label : address;
        Component description = title.equals(address) ? null : Component.literal(address);
        if (ruled) {
            body.section(Component.literal(title), description);
        } else {
            body.graphics().text(body.font(), Component.literal(title), body.x(), body.y(), SporeTheme.TITLE_COLOR);
            body.advance(body.font().lineHeight + (description == null ? 10 : 4));
            if (description != null) {
                body.graphics().text(body.font(), description, body.x(), body.y(), SporeTheme.MUTED_COLOR);
                body.advance(body.font().lineHeight + 6);
            }
        }
        drawCards(body, groups, -1, null);
    }

    private void drawGroupsBar(Body body, Map<String, List<Group>> elsewhere) {
        drawElsewhereBar(body, elsewhere.values().stream().mapToInt(List::size).sum(), showElsewhere,
                () -> showElsewhere = !showElsewhere);
    }

    /**
     * The separator under this server's groups, at the current row: "Other Servers" set into the
     * line, which opens and shuts what other servers have when clicked. The invites have one too.
     */
    private void drawElsewhereBar(Body body, int count, boolean open, Runnable toggle) {
        GuiGraphicsExtractor gfx = body.graphics();
        var font = body.font();
        int left = body.x();
        int right = body.right() - SporeTheme.CARD_PADDING;
        int top = body.y();
        // A little more than the text's own height, so the line is easy to hit.
        int zoneTop = Math.max(top - 4, body.viewTop());
        int zoneBottom = Math.min(top + ELSEWHERE_H + 3, body.viewBottom());
        boolean hovered = SporeDraw.inside(body.mouseX(), body.mouseY(), left, zoneTop, right - left,
                zoneBottom - zoneTop);
        int color = hovered ? SporeTheme.LABEL_COLOR : SporeTheme.MUTED_COLOR;
        int line = hovered ? SporeTheme.CONTROL_BORDER_ACTIVE : SporeTheme.DIVIDER;

        Component label = RelayLang.text("relay.groups.elsewhere", count);
        // The words and the caret after them, centred, with the line running out to either side.
        int start = (left + right - (font.width(label) + 11)) / 2;
        int caretX = start + font.width(label) + 8;
        gfx.fill(left, top + 3, start - 6, top + 4, line);
        gfx.text(font, label, start, top, color, false);
        // Pointing down when shut, up when open.
        int tipY = top + 3 + (open ? -1 : 1);
        for (int i = 0; i < 3; i++) {
            int rowY = tipY + (open ? i : -i);
            gfx.fill(caretX - i, rowY, caretX + i + 1, rowY + 1, color);
        }
        gfx.fill(caretX + 9, top + 3, right, top + 4, line);
        if (zoneBottom > zoneTop) {
            body.addZone(new Zone(left, zoneTop, right, zoneBottom,
                    MenuControls.clicking(toggle), CursorTypes.POINTING_HAND));
        }
    }

    /** Create, at the right end of the heading just drawn, centred on its text. */
    private void drawCreateButton(Body body) {
        drawHeadingButton(body, MenuControls.adding(RelayLang.text("relay.groups.create")), () -> prompt(
                RelayLang.text("relay.groups.create.prompt"), createName, MenuControls.adding(RelayLang.text("relay.groups.create")),
                this::createGroup));
    }

    private void drawHeadingButton(Body body, Component label, Runnable onPress) {
        // section() left the row a line and 10px under the heading's top.
        int headingTop = body.y() - body.font().lineHeight - 10;
        int width = 70;
        int top = headingTop + 4 - SporeTheme.CONTROL_H / 2;
        MenuControls.drawButton(body, body.controlX(width), top, width, label, MenuControls.Tone.GO, onPress);
    }

    // ------------------------------------------------------------ blocked players

    /** The blocked players, a row each with Unblock, and Block to add one by name. */
    private void drawBlocked(Body body) {
        int scroll = body.viewTop() + SporeTheme.CARD_PADDING - body.y();
        body.section(RelayLang.text("relay.blocked.section"));
        drawHeadingButton(body, MenuControls.adding(RelayLang.text("relay.blocked.add")), this::openBlock);
        if (blockMissing != null) {
            body.label(RelayLang.text("relay.config.lookup_failed", blockMissing));
            body.advance(8);
        }
        List<Map.Entry<UUID, String>> players = new ArrayList<>();
        config.blocked.forEach((key, name) -> {
            try {
                players.add(Map.entry(UUID.fromString(key), name));
            } catch (IllegalArgumentException e) {
                // Not a UUID: a hand-edited config.
            }
        });
        players.sort(Map.Entry.comparingByValue(String.CASE_INSENSITIVE_ORDER));
        drawBox(body, players, scroll, RelayLang.text("relay.blocked.none"), 0, this::drawBlockedCard);
    }

    /** One blocked player's card: their face and name, and Unblock at the right end. */
    private void drawBlockedCard(Body body, Map.Entry<UUID, String> player, int left, int top, int right) {
        GuiGraphicsExtractor gfx = body.graphics();
        var font = body.font();
        SporeDraw.roundedPanel(gfx, left, top, right, top + ROW_H, SporeTheme.PANEL_RADIUS, cardFill(),
                SporeTheme.CARD_BORDER);
        int textY = top + (ROW_H - 8) / 2;
        MenuControls.drawFaceAndName(gfx, font, player.getKey(), player.getValue(), left + 8, textY,
                SporeTheme.LABEL_COLOR, false);
        Component unblock = RelayLang.text("relay.blocked.remove");
        if (textY - 4 >= body.viewTop() && textY + 8 <= body.viewBottom()) {
            MenuControls.drawDangerText(body, unblock, right - 8 - font.width(unblock), textY, () -> {
                config.unblock(player.getKey());
                config.save();
            });
        }
    }

    /** The name Block last failed to find, said on the page until it is used again. */
    private String blockMissing;

    private void openBlock() {
        blockMissing = null;
        inviteTo = null;
        suggestBox = blockName;
        suggestions = List.of();
        prompt(RelayLang.text("relay.blocked.prompt"), blockName, MenuControls.adding(RelayLang.text("relay.blocked.add")), this::block);
    }

    private void block(String typed) {
        resolve(TeamConfig.currentRelayScope(), typed, (id, name) -> {
            if (!id.equals(Groups.self())) {
                config.block(id, name);
                config.save();
            }
        }, () -> blockMissing = typed.trim());
    }

    /** Finds who {@code typed} is: in the tab list, else seen on {@code server}, else by looking them up. */
    private static void resolve(String server, String typed, BiConsumer<UUID, String> found, Runnable missing) {
        String name = typed.trim();
        if (name.isEmpty()) {
            return;
        }
        PlayerInfo listed = Minecraft.getInstance().getConnection() != null
                ? Minecraft.getInstance().getConnection().getPlayerInfo(name) : null;
        // Only a Mojang UUID (version 4) will do: an offline-mode server makes its own up, which no
        // relay message carries.
        if (listed != null && listed.getProfile().id().version() == 4) {
            found.accept(listed.getProfile().id(), listed.getProfile().name());
            return;
        }
        SeenPlayers.Seen seen = SeenPlayers.named(server, name);
        if (seen != null && seen.id().version() == 4) {
            found.accept(seen.id(), seen.name());
            return;
        }
        NameLookup.resolve(name).whenComplete((resolved, err) -> Minecraft.getInstance().execute(() -> {
            if (resolved != null) {
                found.accept(resolved.id(), resolved.name());
            } else {
                missing.run();
            }
        }));
    }

    // ------------------------------------------------------------ before joining

    /** A question to answer before joining a group, with a "Don't show this again" box if dismissable. */
    private record Ask(Component title, Component message, boolean dismissable, Runnable onJoin,
                       Runnable onAbort) {
    }

    private Ask asking;
    private boolean dontAskAgain;
    /** Where the question's buttons and box were last drawn: left, top, right, bottom. */
    private int[] askAbort;
    private int[] askJoin;
    private int[] askCheck;

    /**
     * Asks whatever should be asked before {@code invite} is taken -- blocked players in the group,
     * then what joining shares -- and runs {@code join} if every answer is Join.
     *
     * @param done run once the player has answered, either way
     */
    public void askToJoin(Groups.Invite invite, Runnable join, Runnable done) {
        Runnable finish = () -> {
            join.run();
            done.run();
        };
        Runnable sharing = () -> {
            if (!JoinChecks.warnsSharing(config, invite)) {
                finish.run();
                return;
            }
            List<String> shared = new ArrayList<>();
            shared.add(RelayLang.text("relay.config.share_location").getString());
            if (config.shareArmor) {
                shared.add(RelayLang.text("relay.config.share_armor").getString());
            }
            if (config.shareHealth) {
                shared.add(RelayLang.text("relay.config.share_health").getString());
            }
            ask(new Ask(RelayLang.text("relay.join.sharing.title"),
                    RelayLang.text("relay.join.sharing", JoinChecks.list(shared)), true, finish, done));
        };
        List<String> blocked = JoinChecks.blockedIn(config, invite);
        if (blocked.isEmpty()) {
            sharing.run();
        } else {
            ask(new Ask(RelayLang.text("relay.join.blocked.title"),
                    RelayLang.text("relay.join.blocked", JoinChecks.list(blocked)), false, sharing, done));
        }
    }

    private void ask(Ask next) {
        asking = next;
        dontAskAgain = false;
        askAbort = askJoin = askCheck = null;
        closeMenu();
        suggestions = List.of();
        setFocused(null);
    }

    private void answerAsk(boolean join) {
        Ask was = asking;
        asking = null;
        // Remembered only on Join: after Abort it would join unasked next time.
        if (join && was.dismissable() && dontAskAgain) {
            config.shareWarningDismissed = true;
            config.save();
        }
        (join ? was.onJoin() : was.onAbort()).run();
    }

    private void drawAsk(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        graphics.nextStratum();
        graphics.fill(0, 0, width, height, SporeTheme.SCREEN_BACKDROP);
        int pad = SporeTheme.CARD_PADDING;
        int boxWidth = Math.min(260, width - 2 * SporeTheme.MARGIN);
        var lines = font.split(asking.message(), boxWidth - 2 * pad);
        int lineH = font.lineHeight + 2;
        int checkH = asking.dismissable() ? 18 : 0;
        int boxHeight = pad + lineH + 6 + lines.size() * lineH + pad + checkH + SporeTheme.CONTROL_H + pad;
        int left = (width - boxWidth) / 2;
        int top = (height - boxHeight) / 2;
        SporeDraw.roundedPanel(graphics, left, top, left + boxWidth, top + boxHeight, SporeTheme.PANEL_RADIUS,
                SporeTheme.CONTROL_FILL_ACTIVE | 0xFF000000, SporeTheme.CARD_BORDER);
        int y = top + pad;
        graphics.text(font, asking.title(), (width - font.width(asking.title())) / 2, y, SporeTheme.TITLE_COLOR,
                false);
        y += lineH + 6;
        for (var line : lines) {
            graphics.text(font, line, (width - font.width(line)) / 2, y, SporeTheme.TEXT_COLOR, false);
            y += lineH;
        }
        y += pad;
        if (asking.dismissable()) {
            Component again = RelayLang.text("relay.join.dont_show");
            int rowWidth = 10 + 5 + font.width(again);
            int x = (width - rowWidth) / 2;
            askCheck = new int[] {x, y, x + rowWidth, y + 10};
            boolean lit = within(askCheck, mouseX, mouseY);
            // Two plain fills, not a panel: rounded corners at this size read as a radio button.
            graphics.fill(x, y, x + 10, y + 10,
                    lit ? SporeTheme.CONTROL_BORDER_ACTIVE : SporeTheme.LABEL_COLOR);
            graphics.fill(x + 1, y + 1, x + 9, y + 9, SporeTheme.CONTROL_FILL | 0xFF000000);
            if (dontAskAgain) {
                graphics.blit(GuiPipeline.TEXTURED, ACCEPT, x + 1, y + 1, 0, 0, 8, 8, 8, 8, ONLINE_DOT);
            }
            graphics.text(font, again, x + 15, y + 1, lit ? SporeTheme.TEXT_HOVER_COLOR : SporeTheme.LABEL_COLOR,
                    false);
            y += checkH;
        }
        int buttonWidth = 90;
        askAbort = new int[] {width / 2 - buttonWidth - 4, y, width / 2 - 4, y + SporeTheme.CONTROL_H};
        askJoin = new int[] {width / 2 + 4, y, width / 2 + 4 + buttonWidth, y + SporeTheme.CONTROL_H};
        drawAskButton(graphics, askAbort, RelayLang.text("relay.join.abort"), false, mouseX, mouseY);
        drawAskButton(graphics, askJoin, RelayLang.text("relay.join.join"), true, mouseX, mouseY);
        if (within(askAbort, mouseX, mouseY) || within(askJoin, mouseX, mouseY)
                || askCheck != null && within(askCheck, mouseX, mouseY)) {
            graphics.requestCursor(CursorTypes.POINTING_HAND);
        }
    }

    private void drawAskButton(GuiGraphicsExtractor graphics, int[] at, Component label, boolean go, int mouseX,
                               int mouseY) {
        boolean hovered = within(at, mouseX, mouseY);
        int fill = go ? (hovered ? SporeTheme.GO_FILL_HOVER : SporeTheme.GO_FILL)
                : (hovered ? SporeTheme.BUTTON_FILL_HOVER : SporeTheme.BUTTON_FILL);
        int border = go ? (hovered ? SporeTheme.GO_TEXT : SporeTheme.GO_BORDER)
                : (hovered ? SporeTheme.CONTROL_BORDER_ACTIVE : SporeTheme.CONTROL_BORDER);
        SporeDraw.panel(graphics, at[0], at[1], at[2], at[3], fill, border);
        SporeDraw.centered(graphics, font, label, at[0], at[1], at[2] - at[0], at[3] - at[1],
                go ? SporeTheme.GO_TEXT : SporeTheme.BUTTON_TEXT);
    }

    private static boolean within(int[] box, double x, double y) {
        return box != null && x >= box[0] && x < box[2] && y >= box[1] && y < box[3];
    }

    /** Opens the Block popup, for the client gametest. */
    public void openBlockForTest() {
        openBlock();
    }

    /** Where the open question's Abort, Join and box are, or null if none is open; for the client gametest. */
    public int[][] askForTest() {
        return asking == null ? null : new int[][] {askAbort, askJoin, askCheck};
    }

    /** The open question's words, or null; for the client gametest. */
    public String askTextForTest() {
        return asking == null ? null : asking.message().getString();
    }

    /**
     * The invites to groups on this server, a card each in a dark box, and under it those to other
     * servers' groups, shut away as the groups tab does with theirs. Away from any server, all of
     * them are in the one box.
     */
    private void drawInvites(Body body) {
        int scroll = body.viewTop() + SporeTheme.CARD_PADDING - body.y();
        List<Groups.Invite> here = new ArrayList<>();
        List<Groups.Invite> elsewhere = new ArrayList<>();
        for (Groups.Invite invite : Groups.invites()) {
            (!everyServer && Groups.isHere(invite.server()) ? here : elsewhere).add(invite);
        }
        body.section(RelayLang.text("relay.groups.invites"));
        Component none = RelayLang.text("relay.groups.invites.none");
        if (everyServer) {
            drawBox(body, elsewhere, scroll, none, 0, (b, i, l, t, r) -> drawInvite(b, i, l, t, r, true));
            return;
        }
        CardDraw<Groups.Invite> ours = (b, i, l, t, r) -> drawInvite(b, i, l, t, r, false);
        if (elsewhere.isEmpty()) {
            drawBox(body, here, scroll, none, 0, ours);
        } else if (showElsewhereInvites) {
            drawBox(body, here, -1, none, 0, ours);
            drawInvitesBar(body, elsewhere.size());
            body.advance(ELSEWHERE_H + 8);
            drawBox(body, elsewhere, -1, null, 0, (b, i, l, t, r) -> drawInvite(b, i, l, t, r, true));
        } else {
            boolean fills = drawBox(body, here, scroll, none, 10 + ELSEWHERE_H, ours);
            drawInvitesBar(body, elsewhere.size());
            body.advance(ELSEWHERE_H + (fills ? 0 : 6) - SporeTheme.CARD_PADDING);
        }
    }

    private void drawInvitesBar(Body body, int count) {
        drawElsewhereBar(body, count, showElsewhereInvites, () -> showElsewhereInvites = !showElsewhereInvites);
    }

    /**
     * One invite's card: the group's name and a face for each member who fits, the owner first, and
     * a square tick and cross at the right end. With {@code elsewhere}, hovering the card shows the
     * server's address above it.
     */
    private void drawInvite(Body body, Groups.Invite invite, int left, int top, int right, boolean elsewhere) {
        GuiGraphicsExtractor gfx = body.graphics();
        var font = body.font();
        int bottom = top + ROW_H;
        int mx = body.mouseX();
        int my = body.mouseY();
        boolean inView = my >= body.viewTop() && my < body.viewBottom();
        SporeDraw.roundedPanel(gfx, left, top, right, bottom, SporeTheme.PANEL_RADIUS, cardFill(),
                SporeTheme.CARD_BORDER);
        int mid = top + ROW_H / 2;

        int acceptLeft = right - 6 - SQUARE;
        int declineLeft = acceptLeft - 4 - SQUARE;
        int buttonTop = mid - SQUARE / 2;
        boolean clickable = buttonTop >= body.viewTop() && buttonTop + SQUARE <= body.viewBottom();
        // Half out of the view, a card's buttons are drawn the same but do nothing, so no click
        // lands past its edge.
        drawIconButton(body, declineLeft, buttonTop, REJECT, MARK, MenuControls.Tone.DANGER,
                clickable ? () -> Groups.answer(invite, false) : () -> { });
        drawIconButton(body, acceptLeft, buttonTop, ACCEPT, MARK, MenuControls.Tone.GO,
                clickable ? () -> askToJoin(invite, () -> Groups.answer(invite, true), () -> { }) : () -> { });

        int textY = mid - 4;
        String name = SporeDraw.trim(font, invite.name(), (right - left) / 3);
        gfx.text(font, Component.literal(name), left + 8, textY, SporeTheme.TITLE_COLOR, false);
        int x = left + 8 + font.width(name) + 8;
        int faceTop = textY - 3;
        List<Group.Member> members = new ArrayList<>(invite.members() == null ? List.of() : invite.members());
        members.sort(Comparator.comparing((Group.Member m) -> !m.id.equals(invite.fromId()))
                .thenComparing(m -> m.name == null ? "" : m.name, String.CASE_INSENSITIVE_ORDER));
        int fits = Math.max(0, (declineLeft - 8 - x + FACE_GAP) / (FACE + FACE_GAP));
        int shown = members.size() <= fits ? members.size() : Math.max(0, fits - 1);
        boolean onFace = false;
        for (int i = 0; i < shown; i++) {
            Group.Member m = members.get(i);
            MenuControls.drawFace(gfx, safe(m), x, textY);
            if (inView && mx >= x && mx < x + FACE && my >= faceTop && my < faceTop + FACE) {
                faceTip = new FaceTip(config.displayName(m.id, m.name), x + FACE / 2, faceTop);
                onFace = true;
            }
            x += FACE + FACE_GAP;
        }
        if (shown < members.size()) {
            gfx.text(font, Component.literal("+" + (members.size() - shown)), x + 1, textY,
                    SporeTheme.MUTED_COLOR, false);
        }
        // Pinned to the card rather than following the pointer; a face or button names itself instead.
        if (elsewhere && !onFace && inView && mx >= left && mx < declineLeft && my >= top && my < bottom) {
            faceTip = new FaceTip(Groups.address(invite.server()), (left + right) / 2, top);
        }
    }

    /**
     * A square button in {@code tone} with a white icon of {@code size} in its middle, tinted the
     * tone's text colour, or for a plain button the labels' colour, brighter under the pointer.
     */
    private static void drawIconButton(Body body, int x, int top, Identifier icon, int size,
                                       MenuControls.Tone tone, Runnable run) {
        drawIconButton(body, x, top, icon, size, null, tone, run);
    }

    /** A square icon button's name, pinned above it like a face's while the pointer is on it. */
    private void tipFor(Body body, int x, int top, Component name) {
        int my = body.mouseY();
        if (my >= body.viewTop() && my < body.viewBottom()
                && SporeDraw.inside(body.mouseX(), my, x, top, SQUARE, SQUARE)) {
            faceTip = new FaceTip(name.getString(), x + SQUARE / 2, top);
        }
    }

    /** How wide {@link #drawIconButton} makes a button with {@code label} after its icon. */
    private static int iconButtonWidth(Body body, int size, Component label) {
        return label == null ? SQUARE : 6 + size + 4 + body.font().width(label) + 7;
    }

    /**
     * A button in {@code tone} with a white icon of {@code size}, tinted the tone's text colour,
     * or for a plain button the labels' colour, brighter under the pointer. Square with the icon
     * in its middle, or with {@code label} after the icon and as wide as the two need.
     */
    private static void drawIconButton(Body body, int x, int top, Identifier icon, int size, Component label,
                                       MenuControls.Tone tone, Runnable run) {
        int width = iconButtonWidth(body, size, label);
        MenuControls.drawButton(body, x, top, width, Component.empty(), tone, run);
        boolean hovered = SporeDraw.inside(body.mouseX(), body.mouseY(), x, top, width, SQUARE);
        int tint = switch (tone) {
            case GO -> ONLINE_DOT;
            case DANGER -> MARK_RED;
            case PLAIN -> hovered ? SporeTheme.TITLE_COLOR : SporeTheme.LABEL_COLOR;
        };
        int iconX = label == null ? x + (SQUARE - size) / 2 : x + 6;
        body.graphics().blit(GuiPipeline.TEXTURED, icon, iconX, top + (SQUARE - size) / 2,
                0, 0, size, size, size, size, tint);
        if (label != null) {
            body.graphics().text(body.font(), label, iconX + size + 4, top + (SQUARE - 8) / 2, tint, false);
        }
    }

    private void createGroup(String name) {
        Groups.create(name);
    }

    /** Opens the Create popup, for the client gametest. */
    public void openCreateForTest() {
        prompt(RelayLang.text("relay.groups.create.prompt"), createName, MenuControls.adding(RelayLang.text("relay.groups.create")),
                this::createGroup);
    }

    /** Asks for the name of a player to invite to {@code g}. */
    private void openInvite(Group g) {
        finishRename(true);
        inviteTo = g;
        suggestBox = inviteName;
        suggestions = List.of();
        prompt(RelayLang.text("relay.groups.invite.prompt"), inviteName,
                MenuControls.adding(RelayLang.text("relay.groups.invite.send")),
                typed -> invite(g, typed));
    }

    // --------------------------------------------------- invite suggestions

    private static final int SUGGESTIONS = 6;
    private static final int SUGGESTION_H = 18;
    /** The group the open Invite popup is for. */
    private Group inviteTo;
    /** The box of the popup suggestions are for: Invite's or Block's. */
    private SporeTextBox suggestBox;
    /** The players offered under the Invite popup's box, and the one the arrow keys are on, or -1. */
    private List<SeenPlayers.Seen> suggestions = List.of();
    private int suggestion = -1;
    /** Where the list was last drawn: left, top, right, bottom. */
    private int[] suggestionsArea;

    /** Offers the players seen on the group's server that what has been typed could be. */
    private void suggest(String typed) {
        suggestion = -1;
        List<UUID> except = new ArrayList<>();
        except.add(Groups.self());
        inviteTo.members.forEach(m -> except.add(safe(m)));
        inviteTo.invited.forEach(m -> except.add(safe(m)));
        offer(inviteTo.server, typed, except);
    }

    private void suggestBlock(String typed) {
        suggestion = -1;
        List<UUID> except = new ArrayList<>();
        except.add(Groups.self());
        config.blocked.keySet().forEach(id -> {
            try {
                except.add(UUID.fromString(id));
            } catch (IllegalArgumentException ignored) {
                // not a uuid; skip
            }
        });
        offer(TeamConfig.currentRelayScope(), typed, except);
    }

    private void offer(String server, String typed, List<UUID> except) {
        except.removeIf(java.util.Objects::isNull);
        suggestions = SeenPlayers.matching(server, typed, except, SUGGESTIONS);
        // The whole name typed already: nothing left to suggest.
        if (suggestions.size() == 1 && suggestions.get(0).name().equals(typed.trim())) {
            suggestions = List.of();
        }
    }

    private void pickSuggestion(int index) {
        suggestBox.setValue(suggestions.get(index).name());
        suggestions = List.of();
    }

    /** Whether the list is up. The popup is the only place its box is ever shown. */
    private boolean suggesting() {
        return !suggestions.isEmpty() && suggestBox != null && suggestBox.widget().isVisible();
    }

    /** The suggestion at this point, or -1. */
    private int suggestionAt(double x, double y) {
        if (suggestionsArea == null || x < suggestionsArea[0] || x >= suggestionsArea[2]
                || y < suggestionsArea[1] + 2 || y >= suggestionsArea[3] - 2) {
            return -1;
        }
        return (int) (y - suggestionsArea[1] - 2) / SUGGESTION_H;
    }

    /** Over the popup, which the screen draws last of all, so after everything it draws. */
    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        // With a question open nothing under it lights up.
        if (asking != null) {
            graphics.extractWithoutMouse(() -> super.extractRenderState(graphics));
        } else {
            super.extractRenderState(graphics);
        }
        suggestionsArea = null;
        if (asking != null) {
            drawAsk(graphics, graphics.mouseX(), graphics.mouseY());
            return;
        }
        if (!suggesting()) {
            return;
        }
        var box = suggestBox.widget();
        int middle = box.getY() - 1 + box.getHeight() / 2;
        int top = middle + SporeTheme.CONTROL_H / 2 + 2;
        // The box is inset by 5 from the frame drawn around it.
        int left = box.getX() - 5;
        int right = box.getX() + box.getWidth() + 5;
        // No more than fit above the window's foot, where it is a small one.
        int fits = Math.max(1, (height - top - 6) / SUGGESTION_H);
        if (suggestions.size() > fits) {
            suggestions = suggestions.subList(0, fits);
            suggestion = Math.min(suggestion, fits - 1);
        }
        int bottom = top + 4 + suggestions.size() * SUGGESTION_H;
        suggestionsArea = new int[] {left, top, right, bottom};
        graphics.nextStratum();
        SporeDraw.panel(graphics, left, top, right, bottom, SporeTheme.CONTROL_FILL_ACTIVE | 0xFF000000,
                SporeTheme.CONTROL_BORDER_ACTIVE);
        int hovered = suggestionAt(graphics.mouseX(), graphics.mouseY());
        for (int i = 0; i < suggestions.size(); i++) {
            int rowTop = top + 2 + i * SUGGESTION_H;
            boolean lit = i == hovered || i == suggestion;
            if (lit) {
                graphics.fill(left + 1, rowTop, right - 1, rowTop + SUGGESTION_H, SporeTheme.ROW_HOVER);
            }
            SeenPlayers.Seen player = suggestions.get(i);
            MenuControls.drawFaceAndLabel(graphics, font, player.id(), player.name(), left + 5, rowTop + 5,
                    lit ? SporeTheme.TEXT_HOVER_COLOR : SporeTheme.TEXT_COLOR, false);
        }
        if (hovered >= 0) {
            graphics.requestCursor(CursorTypes.POINTING_HAND);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        if (asking != null) {
            // Not a double click's second half, which would answer the next question unread.
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && !doubled) {
                if (within(askCheck, event.x(), event.y())) {
                    MenuControls.clicking(() -> dontAskAgain = !dontAskAgain).run();
                } else if (within(askAbort, event.x(), event.y())) {
                    MenuControls.clicking(() -> answerAsk(false)).run();
                } else if (within(askJoin, event.x(), event.y())) {
                    MenuControls.clicking(() -> answerAsk(true)).run();
                }
            }
            return true;
        }
        if (suggesting() && suggestionsArea != null) {
            int at = suggestionAt(event.x(), event.y());
            if (at >= 0) {
                MenuControls.clicking(() -> pickSuggestion(at)).run();
            } else {
                // Anywhere else puts the list away, as with any dropdown, and does nothing more:
                // the popup's buttons may be under it.
                suggestions = List.of();
            }
            return true;
        }
        return super.mouseClicked(event, doubled);
    }

    /** The arrows move through the suggestions; Tab takes one, the first if none is lit, as does Enter on a lit one. */
    @Override
    public boolean keyPressed(KeyEvent event) {
        if (asking != null) {
            // Escape aborts; nothing else answers, so a stray Enter cannot join.
            if (event.isEscape()) {
                answerAsk(false);
            }
            return true;
        }
        if (suggesting()) {
            int count = suggestions.size();
            if (event.key() == InputConstants.KEY_DOWN) {
                suggestion = (suggestion + 1) % count;
                return true;
            }
            if (event.key() == InputConstants.KEY_UP) {
                suggestion = suggestion <= 0 ? count - 1 : suggestion - 1;
                return true;
            }
            if (event.key() == InputConstants.KEY_TAB || event.isConfirmation() && suggestion >= 0) {
                pickSuggestion(Math.max(suggestion, 0));
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaX, double deltaY) {
        return asking != null || super.mouseScrolled(mouseX, mouseY, deltaX, deltaY);
    }

    /** The names being suggested, for the client gametest. */
    public List<String> suggestionsForTest() {
        return suggesting() ? suggestions.stream().map(SeenPlayers.Seen::name).toList() : List.of();
    }

    /** Where the suggestions were drawn, for the client gametest. */
    public int[] suggestionsAreaForTest() {
        return suggestionsArea;
    }

    /** What is in the Invite popup's box, for the client gametest. */
    public String inviteTextForTest() {
        return inviteName.value();
    }

    /** Opens the Invite popup for the group with this id, for the client gametest. */
    public void openInviteForTest(String id) {
        openInvite(Groups.get(id));
    }

    /**
     * The groups under a heading, a row each, in a dark box. The box's top is as far below the
     * heading's text as that text is below the top of the panel, so the two spacings match.
     */
    private void drawCards(Body body, List<Group> groups, int scroll, Component empty) {
        drawCards(body, groups, scroll, empty, 0);
    }

    /** The same, leaving {@code below} pixels under a filled box for what follows; whether it filled. */
    private boolean drawCards(Body body, List<Group> groups, int scroll, Component empty, int below) {
        return drawBox(body, groups, scroll, empty, below, this::drawRow);
    }

    /** Draws one card of a box's list at these edges. */
    private interface CardDraw<T> {
        void draw(Body body, T item, int left, int top, int right);
    }

    /** {@link #drawCards} for any list: the dark box the menu's lists sit in, a card to an item. */
    private <T> boolean drawBox(Body body, List<T> items, int scroll, Component empty, int below,
                                CardDraw<T> card) {
        // section() leaves the row a line and 10px below the heading's top; the box goes a line
        // and CARD_PADDING below it, CARD_PADDING being where the body's first text sits.
        int boxTop = body.y() - 10 + SporeTheme.CARD_PADDING;
        int boxLeft = body.x();
        int boxRight = body.right() - SporeTheme.CARD_PADDING;
        int inner = Math.max(0, items.size() * ROW_H + (items.size() - 1) * ROW_GAP);
        // An empty box that may not fill the view still needs the height of a row for its words.
        if (items.isEmpty() && empty != null) {
            inner = ROW_H;
        }
        int boxBottom = boxTop + 2 * CARDS_BOX_PAD + inner;
        // With a scroll given, the box reaches down to the foot of the view, as the invites'
        // does, until there are more cards than fit; then it ends after them and the page
        // scrolls. The view's foot is taken unscrolled, so scrolling cannot change which.
        int fillBottom = scroll >= 0 ? body.viewBottom() - 6 - scroll - below : Integer.MIN_VALUE;
        boolean fills = boxBottom <= fillBottom;
        if (fills) {
            boxBottom = fillBottom;
        }
        GuiGraphicsExtractor gfx = body.graphics();
        SporeDraw.roundedPanel(gfx, boxLeft, boxTop, boxRight, boxBottom, SporeTheme.PANEL_RADIUS,
                boxFill(), SporeTheme.CARD_BORDER);
        if (items.isEmpty() && empty != null) {
            var font = body.font();
            gfx.text(font, empty, (boxLeft + boxRight - font.width(empty)) / 2, (boxTop + boxBottom) / 2 - 4,
                    SporeTheme.MUTED_COLOR, false);
        }
        int top = boxTop + CARDS_BOX_PAD;
        for (T item : items) {
            card.draw(body, item, boxLeft + CARDS_BOX_PAD, top, boxRight - CARDS_BOX_PAD);
            top += ROW_H + ROW_GAP;
        }
        if (scroll < 0 || below > 0) {
            // One of several boxes: the next heading follows 10px below.
            body.advance(boxBottom + 10 - body.y());
        } else {
            // The page's last box. Filling, the page ends exactly at the view's foot and does not
            // scroll; otherwise it ends the same 6px below the box, reached by scrolling.
            body.advance(boxBottom - body.y() - SporeTheme.CARD_PADDING + (fills ? 0 : 6));
        }
        return fills;
    }

    /** One group's row, from {@code top}: its name, its members' faces, and who is on. Opens its chat. */
    private void drawRow(Body body, Group g, int left, int top, int right) {
        GuiGraphicsExtractor gfx = body.graphics();
        var font = body.font();
        Set<UUID> online = Groups.online(g.id);
        int bottom = top + ROW_H;
        int mx = body.mouseX();
        int my = body.mouseY();
        boolean inView = my >= body.viewTop() && my < body.viewBottom();
        boolean hovered = inView && mx >= left && mx < right && my >= top && my < bottom;
        SporeDraw.roundedPanel(gfx, left, top, right, bottom, SporeTheme.PANEL_RADIUS, cardFill(),
                hovered ? SporeTheme.CONTROL_BORDER_ACTIVE : SporeTheme.CARD_BORDER);
        if (hovered) {
            gfx.fill(left + 1, top + 1, right - 1, bottom - 1, SporeTheme.ROW_HOVER);
        }
        int zoneTop = Math.max(top, body.viewTop());
        int zoneBottom = Math.min(bottom, body.viewBottom());
        if (zoneBottom > zoneTop) {
            body.addZone(new Zone(left, zoneTop, right, zoneBottom, MenuControls.clicking(() -> openChat(g)),
                    CursorTypes.POINTING_HAND));
        }

        // Who is on, at the right end.
        int nameTop = top + (ROW_H - SporeTheme.CONTROL_H) / 2;
        int onlineCount = 0;
        for (Group.Member m : g.members) {
            if (online.contains(safe(m))) {
                onlineCount++;
            }
        }
        // A dot and how many are on, green when anyone is and red when no one is, then a person
        // and how many members there are.
        String total = String.valueOf(g.members.size());
        String on = String.valueOf(onlineCount);
        int dot = 8;
        int onlineWidth = 7 + dot + 4 + font.width(on) + 8 + ICON + 3 + font.width(total) + 7;
        int onlineLeft = right - 6 - onlineWidth;
        SporeDraw.roundedPanel(gfx, onlineLeft, nameTop, right - 6, nameTop + SporeTheme.CONTROL_H,
                SporeTheme.CONTROL_RADIUS, SporeTheme.CONTROL_FILL, SporeTheme.CONTROL_BORDER);
        int px = onlineLeft + 7;
        int dotY = nameTop + (SporeTheme.CONTROL_H - dot) / 2 - 1;
        SporeDraw.roundedFill(gfx, px, dotY, px + dot, dotY + dot, 3,
                onlineCount > 0 ? ONLINE_DOT : OFFLINE_DOT);
        px += dot + 4;
        gfx.text(font, Component.literal(on), px, nameTop + 6, SporeTheme.LABEL_COLOR, false);
        px += font.width(on) + 8;
        gfx.blit(GuiPipeline.TEXTURED, MEMBERS, px, nameTop + (SporeTheme.CONTROL_H - ICON) / 2, 0, 0,
                ICON, ICON, ICON, ICON, SporeTheme.LABEL_COLOR);
        px += ICON + 3;
        gfx.text(font, Component.literal(total), px, nameTop + 6, SporeTheme.LABEL_COLOR, false);

        // The name, then a face for each member, online first, for as many as fit.
        int textY = nameTop + 6;
        String name = SporeDraw.trim(font, g.name, (right - left) / 3);
        gfx.text(font, Component.literal(name), left + 8, textY, SporeTheme.TITLE_COLOR, false);
        int x = left + 8 + font.width(name) + 8;
        int faceTop = textY - 3;
        List<Group.Member> members = ordered(g, online);
        int room = onlineLeft - 8 - x;
        int fits = Math.max(0, (room + FACE_GAP) / (FACE + FACE_GAP));
        int shown = members.size() <= fits ? members.size() : Math.max(0, fits - 1);
        for (int i = 0; i < shown; i++) {
            Group.Member m = members.get(i);
            UUID id = safe(m);
            MenuControls.drawFace(gfx, id, x, textY);
            boolean isOn = online.contains(id);
            if (!isOn) {
                gfx.fill(x, faceTop, x + FACE, faceTop + FACE, OFFLINE_SHADE);
            }
            // A dot in the bottom-right corner, green for on and red for off, ringed in the
            // card's fill so it stands off the face.
            int dotX = x + FACE - 4;
            int dotTop = faceTop + FACE - 4;
            gfx.fill(dotX - 1, dotTop - 1, dotX + 5, dotTop + 5, CARD_FILL);
            gfx.fill(dotX, dotTop, dotX + 4, dotTop + 4, isOn ? ONLINE_DOT : OFFLINE_DOT);
            if (inView && mx >= x && mx < x + FACE && my >= faceTop && my < faceTop + FACE) {
                faceTip = new FaceTip(config.displayName(m.id, m.name), x + FACE / 2, faceTop);
            }
            x += FACE + FACE_GAP;
        }
        if (shown < members.size()) {
            gfx.text(font, Component.literal("+" + (members.size() - shown)), x + 1, textY,
                    SporeTheme.MUTED_COLOR, false);
        }
    }

    /** A face's name, pinned above it, over everything else. */
    @Override
    protected void drawTabOverlay(GuiGraphicsExtractor graphics, Tab tab, int mouseX, int mouseY) {
        if ((tab == Tab.GROUPS || tab == Tab.INVITES) && faceTip != null) {
            Tooltips.drawPointing(graphics, font, faceTip.name(), faceTip.x(), faceTip.top(), width);
        }
    }

    /** Online first, then by name, so the list opens on who is there. */
    private static List<Group.Member> ordered(Group g, Set<UUID> online) {
        List<Group.Member> list = new ArrayList<>(g.members);
        list.sort((a, b) -> {
            boolean ao = online.contains(safe(a));
            boolean bo = online.contains(safe(b));
            if (ao != bo) {
                return ao ? -1 : 1;
            }
            return String.CASE_INSENSITIVE_ORDER.compare(a.name == null ? "" : a.name,
                    b.name == null ? "" : b.name);
        });
        return list;
    }

    // ----------------------------------------------------------------- chat

    private void openChat(Group g) {
        if (g == null) {
            return;
        }
        finishRename(true);
        chatFor = g.id;
        chatScroll = 0;
        chatGlide.jump(0);
        Groups.requestHistory(g, false);
        setFocused(chatBox.widget());
    }

    /**
     * A group's chat: Back, the group's name and its settings cog along the top; the messages,
     * newest at the bottom; and a bar to type in at the foot. It fills the view, so it never
     * scrolls as a page; the messages scroll inside their window instead.
     */
    private void drawChat(Body body, Group g) {
        GuiGraphicsExtractor gfx = body.graphics();
        var font = body.font();
        boolean owner = g.ownedBy(Groups.self());
        int left = body.x();
        int right = body.right() - SporeTheme.CARD_PADDING;
        int top = body.y() - 4;

        drawIconButton(body, left, top, BACK, COG_SIZE, MenuControls.Tone.PLAIN, () -> {
            finishRename(true);
            chatFor = null;
        });
        tipFor(body, left, top, RelayLang.text("relay.groups.back"));
        int mid = (left + right) / 2;
        if (g.id.equals(renaming)) {
            renameBox.place(gfx, mid - 70, top, 140, body.viewTop(), body.viewBottom(), renameBox.isFocused());
            body.addZone(new Zone(mid - 70, top, mid + 70, top + SporeTheme.CONTROL_H,
                    () -> setFocused(renameBox.widget()), CursorTypes.IBEAM));
        } else {
            String name = SporeDraw.trim(font, g.name, right - left - 2 * 80);
            int w = font.width(name);
            gfx.text(font, Component.literal(name), mid - w / 2, top + 6, SporeTheme.TITLE_COLOR, false);
            if (owner) {
                hits.add(new Hit(mid - w / 2 - 4, top, mid + w / 2 + 4, top + SporeTheme.CONTROL_H,
                        null, () -> startRename(g)));
            }
        }
        // The settings cog in a square button at the right, and the mute switch beside it.
        int cogLeft = right - SQUARE;
        drawIconButton(body, cogLeft, top, COG, COG_SIZE, MenuControls.Tone.PLAIN, () -> {
            finishRename(true);
            settingsFor = g.id;
        });
        tipFor(body, cogLeft, top, RelayLang.text("relay.groups.settings"));
        boolean muted = config.prefs(g.id).muted;
        int muteLeft = cogLeft - 4 - SQUARE;
        drawIconButton(body, muteLeft, top, muted ? SOUND_OFF : SOUND_ON, COG_SIZE, MenuControls.Tone.PLAIN,
                () -> toggleGroupMute(g));
        tipFor(body, muteLeft, top, RelayLang.text(muted ? "relay.groups.chat.unmute" : "relay.groups.chat.mute"));
        // Inviting, for whoever the group lets: a popup asking for the player's name.
        if (owner || g.invites || g.isAdmin(Groups.self())) {
            int inviteLeft = muteLeft - 4 - SQUARE;
            drawIconButton(body, inviteLeft, top, INVITE, COG_SIZE, MenuControls.Tone.PLAIN, () -> openInvite(g));
            tipFor(body, inviteLeft, top, RelayLang.text("relay.groups.invite"));
        }
        body.advance(SporeTheme.CONTROL_H + 8);

        // The bar at the foot, then the window filling what is left between.
        int bottom = body.viewBottom() - 6;
        int barTop = bottom - SporeTheme.CONTROL_H - 8;
        int windowTop = body.y() - 4;
        int windowBottom = barTop - 6;
        drawMessages(body, g, left, windowTop, right, windowBottom);

        SporeDraw.roundedPanel(gfx, left, barTop, right, bottom, SporeTheme.PANEL_RADIUS, cardFill(),
                SporeTheme.CARD_BORDER);
        int sendW = 60;
        int sendX = right - 4 - sendW;
        int boxX = left + 4;
        int boxW = sendX - 4 - boxX;
        chatBox.place(gfx, boxX, barTop + 4, boxW, body.viewTop(), body.viewBottom(), chatBox.isFocused());
        body.addZone(new Zone(boxX, barTop + 4, boxX + boxW, barTop + 4 + SporeTheme.CONTROL_H,
                () -> setFocused(chatBox.widget()), CursorTypes.IBEAM));
        MenuControls.drawButton(body, sendX, barTop + 4, sendW, RelayLang.text("relay.groups.chat.send"),
                MenuControls.Tone.GO, () -> sendChat(g));
        // No further than the page's own top padding short of the bar's foot, so the page is
        // exactly as tall as the view and never scrolls.
        body.advance(bottom - body.y() - SporeTheme.CARD_PADDING);
    }

    /** The messages, wrapped to the window and scrolled from the newest. */
    private void drawMessages(Body body, Group g, int left, int top, int right, int bottom) {
        GuiGraphicsExtractor gfx = body.graphics();
        var font = body.font();
        SporeDraw.roundedPanel(gfx, left, top, right, bottom, SporeTheme.PANEL_RADIUS, boxFill(),
                SporeTheme.CARD_BORDER);
        List<Groups.ChatLine> chat = Groups.chat(g.id).stream()
                .filter(line -> !(line.message() && config.isBlocked(line.from())))
                .toList();
        boolean loading = Groups.chatLoading(g.id);
        // All blocked with older lines still to come falls through, to ask for them.
        if (chat.isEmpty() && !Groups.chatHasMore(g.id)) {
            Component empty = RelayLang.text(loading ? "relay.groups.chat.loading" : "relay.groups.chat.empty");
            gfx.text(font, empty, (left + right - font.width(empty)) / 2, (top + bottom) / 2 - 4,
                    SporeTheme.MUTED_COLOR, false);
            return;
        }
        int lineH = font.lineHeight + 2;
        int textLeft = left + CHAT_PAD + CHAT_HEAD + 3;
        int wrap = right - CHAT_PAD - 6 - textLeft;
        // Each message as its wrapped lines, with the face or icon its first line starts with.
        List<net.minecraft.util.FormattedCharSequence> lines = new ArrayList<>();
        List<Groups.ChatLine> heads = new ArrayList<>();
        List<Integer> heights = new ArrayList<>();
        for (Groups.ChatLine line : chat) {
            String who = config.displayName(String.valueOf(line.from()), line.name());
            Component text = Component.literal(who).withColor(line.argb());
            text = line.message()
                    ? ((net.minecraft.network.chat.MutableComponent) text).append(
                            dev.spog.teamlocator.client.Mentions.styled("  " + line.text(),
                                    net.minecraft.network.chat.Style.EMPTY.withColor(SporeTheme.LABEL_COLOR),
                                    dev.spog.teamlocator.client.Mentions.names(g)))
                    : ((net.minecraft.network.chat.MutableComponent) text).append(
                            Component.literal(" " + Groups.systemText(line.kind())).withColor(SporeTheme.MUTED_COLOR));
            List<net.minecraft.util.FormattedCharSequence> split = font.split(text,
                    g.ownedBy(line.from()) ? wrap - OwnerIcon.SPACE : wrap);
            for (int i = 0; i < split.size(); i++) {
                lines.add(split.get(i));
                heads.add(i == 0 ? line : null);
                heights.add(lineH);
            }
        }
        int innerTop = top + CHAT_PAD;
        int innerBottom = bottom - CHAT_PAD;
        int view = innerBottom - innerTop;
        int total = -2;
        for (int h : heights) {
            total += h;
        }
        // Scrolled to the top, or not yet filling the window: the next older page, if any.
        if (chatScroll >= total - view && Groups.chatHasMore(g.id)) {
            Groups.requestHistory(g, true);
        }
        boolean banner = loading || Groups.chatHasMore(g.id);
        if (banner) {
            // A line at the top for what is still to come, kept above the oldest message.
            lines.add(0, Component.literal(RelayLang.text(loading ? "relay.groups.chat.loading"
                    : "relay.groups.chat.older").getString()).withColor(SporeTheme.MUTED_COLOR).getVisualOrderText());
            heads.add(0, null);
            heights.add(0, lineH);
            total += lineH;
        }
        chatMax = Math.max(0, total - view);
        chatScroll = Math.clamp(chatScroll, 0, chatMax);
        chatArea = new int[] {left, top, right, bottom};
        int shownScroll = chatGlide.toward(chatScroll);
        int clipTop = Math.max(top + 1, body.viewTop());
        int clipBottom = Math.min(bottom - 1, body.viewBottom());
        if (clipBottom > clipTop) {
            gfx.enableScissor(left + 1, clipTop, right - 1, clipBottom);
            int y = innerBottom - total + shownScroll;
            for (int i = 0; i < lines.size(); i++) {
                int h = heights.get(i);
                if (y + h > clipTop && y < clipBottom) {
                    Groups.ChatLine head = heads.get(i);
                    int textY = y + (h - lineH) / 2;
                    if (head != null) {
                        drawHead(gfx, head, left + CHAT_PAD, y, textY);
                    }
                    int x = banner && i == 0 ? left + CHAT_PAD
                            : head != null && !head.message() ? left + CHAT_PAD + ICON + 2 + CHAT_HEAD + 3 : textLeft;
                    if (head != null && g.ownedBy(head.from())) {
                        OwnerIcon.draw(gfx, x, textY);
                        x += OwnerIcon.SPACE;
                    }
                    gfx.text(font, lines.get(i), x, textY, SporeTheme.LABEL_COLOR, false);
                }
                y += h;
            }
            gfx.disableScissor();
        }
        SporeDraw.scrollbar(gfx, right - 5, top + 3, bottom - top - 6, view, total, chatMax - shownScroll);
    }

    /**
     * What a line starts with: a message, its sender's face; a line about the group, its icon --
     * joined, invited, or left and kicked alike -- and then the face of the player it is about.
     * Both centred on the line of text.
     */
    private static void drawHead(GuiGraphicsExtractor gfx, Groups.ChatLine line, int x, int rowTop, int textY) {
        if (!line.message()) {
            drawIcon(gfx, line.kind(), x, textY - 1);
            x += ICON + 2;
        }
        Minecraft mc = Minecraft.getInstance();
        net.minecraft.client.gui.components.PlayerFaceExtractor.extractRenderState(gfx,
                line.from() != null ? dev.spog.teamlocator.client.Skins.of(mc, line.from())
                        : net.minecraft.client.resources.DefaultPlayerSkin.getDefaultSkin(), x, textY, CHAT_HEAD);
    }

    private static void drawIcon(GuiGraphicsExtractor gfx, String kind, int x, int y) {
        Identifier icon = switch (kind) {
            case "joined" -> ICON_JOINED;
            case "invited" -> ICON_INVITED;
            default -> ICON_LEFT;
        };
        gfx.blit(GuiPipeline.TEXTURED, icon, x, y, 0, 0, ICON, ICON, ICON, ICON);
    }

    private void sendChat(Group g) {
        String text = chatBox.value().trim();
        if (text.isEmpty()) {
            setFocused(chatBox.widget());
            return;
        }
        if (Groups.sendChat(g, text)) {
            chatBox.setValue("");
            chatScroll = 0;
        }
        setFocused(chatBox.widget());
    }

    private void saveAndSync() {
        config.save();
        TeamLocatorClient.syncToServer();
    }

    private void toggleGroupMute(Group g) {
        TeamConfig.GroupPrefs prefs = config.prefs(g.id);
        prefs.muted = !prefs.muted;
        saveAndSync();
    }

    private void askToLeave(Group g) {
        boolean owner = g.ownedBy(Groups.self());
        String key = g.members.size() <= 1 ? "relay.groups.leave.confirm_last"
                : (owner ? "relay.groups.leave.confirm_owner" : "relay.groups.leave.confirm");
        confirm(RelayLang.text(key, g.name), RelayLang.text("relay.groups.leave"), () -> {
            Groups.leave(g);
            settingsFor = null;
            chatFor = null;
        });
    }

    private void startRename(Group g) {
        renaming = g.id;
        renameBox.setValue(g.name);
        setFocused(renameBox.widget());
    }

    private void finishRename(boolean keep) {
        if (renaming == null) {
            return;
        }
        Group g = renaming != null ? Groups.get(renaming) : null;
        String name = renameBox.value().trim();
        if (keep && g != null && !name.isEmpty() && !name.equals(g.name)) {
            Groups.rename(g, name);
            g.name = name; // shown now; the relay's copy follows
        }
        renaming = null;
        setFocused(null);
    }

    // ---------------------------------------------------------------- menus

    private void openMemberMenu(Group g, Group.Member m, boolean owner) {
        UUID id = safe(m);
        List<MenuItem> items = new ArrayList<>();
        items.add(new MenuItem(RelayLang.text("relay.groups.menu.nickname"), () -> startNickname(g, m)));
        if (owner) {
            boolean admin = g.isAdmin(id);
            items.add(new MenuItem(RelayLang.text(admin ? "relay.groups.menu.remove_admin"
                    : "relay.groups.menu.make_admin"), true, () -> Groups.setAdmin(g, id, !admin)));
            items.add(new MenuItem(RelayLang.text("relay.groups.menu.transfer"), true, () ->
                    confirm(RelayLang.text("relay.groups.transfer.confirm", m.name, g.name),
                            RelayLang.text("relay.groups.transfer"), () -> Groups.transfer(g, id))));
        }
        // An admin may remove members, though not the owner or another admin.
        if (owner || g.isAdmin(Groups.self()) && !g.ownedBy(id) && !g.isAdmin(id)) {
            items.add(new MenuItem(RelayLang.text("relay.groups.menu.kick"), true, () ->
                    confirm(RelayLang.text("relay.groups.kick.confirm", m.name, g.name),
                            RelayLang.text("relay.groups.kick"), () -> Groups.kick(g, id))));
        }
        lastMenu = items.stream().map(item -> item.label().getString()).toList();
        openMenu(menuX, menuY, items);
    }

    /** The lines of the last menu opened, for the gametest. */
    private List<String> lastMenu = List.of();

    // ------------------------------------------------------------ nicknames

    /** A member's nickname if they have one, else their name; with their face. Returns its end. */
    private int drawName(Body body, Group g, UUID id, Group.Member m, int x, int y, boolean on) {
        int color = on ? SporeTheme.TITLE_COLOR : SporeTheme.MUTED_COLOR;
        String nick = config.nicknames.get(m.id);
        return nick != null && !nick.isBlank()
                ? MenuControls.drawFaceAndLabel(body.graphics(), body.font(), id, nick, x, y, color, g.ownedBy(id))
                : MenuControls.drawFaceAndName(body.graphics(), body.font(), id, m.name, x, y, color, g.ownedBy(id));
    }

    private boolean editingNick(Group g, Group.Member m) {
        return m.id.equals(nicknaming) && g.id.equals(nicknamingIn);
    }

    private void startNickname(Group g, Group.Member m) {
        finishRename(true);
        nicknaming = m.id;
        nicknamingIn = g.id;
        nickBox.setValue(config.nicknames.getOrDefault(m.id, ""));
        setFocused(nickBox.widget());
    }

    /** Keeps what was typed, or with an empty box takes the nickname away. */
    private void finishNickname(boolean keep) {
        if (nicknaming == null) {
            return;
        }
        if (keep) {
            String nick = nickBox.value().trim();
            if (nick.isEmpty()) {
                config.nicknames.remove(nicknaming);
            } else {
                config.nicknames.put(nicknaming, nick);
            }
            config.save();
        }
        nicknaming = null;
        nicknamingIn = null;
        setFocused(null);
    }

    /** When and where the last left click landed, to tell a double click ourselves. */
    private long lastClickMillis;
    private double lastClickX;
    private double lastClickY;

    /** How close together in time two clicks must be to count as a double click. */
    private static final long DOUBLE_CLICK_MILLIS = 400;

    /** Where the right click that opens a menu landed. */
    private int menuX;
    private int menuY;

    private boolean rightClick(double x, double y) {
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit hit = hits.get(i);
            if (hit.contains(x, y) && hit.onRight() != null) {
                menuX = (int) x;
                menuY = (int) y;
                hit.onRight().run();
                return true;
            }
        }
        return false;
    }

    @Override
    protected boolean tabMouseClicked(Tab tab, MouseButtonEvent event, boolean doubled) {
        if (tab != Tab.GROUPS) {
            return false;
        }
        if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
            return rightClick(event.x(), event.y());
        }
        if (renaming != null && !renameBox.widget().isMouseOver(event.x(), event.y())) {
            finishRename(true);
        }
        if (nicknaming != null && !nickBox.widget().isMouseOver(event.x(), event.y())) {
            finishNickname(true);
        }
        long now = Util.getMillis();
        boolean twice = doubled || (now - lastClickMillis <= DOUBLE_CLICK_MILLIS
                && Math.abs(event.x() - lastClickX) <= 4 && Math.abs(event.y() - lastClickY) <= 4);
        lastClickMillis = twice ? 0 : now;
        lastClickX = event.x();
        lastClickY = event.y();
        if (twice) {
            for (int i = hits.size() - 1; i >= 0; i--) {
                Hit hit = hits.get(i);
                if (hit.contains(event.x(), event.y()) && hit.onDouble() != null) {
                    hit.onDouble().run();
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    protected boolean tabMouseScrolled(Tab tab, double mouseX, double mouseY, double deltaY) {
        if (tab != Tab.GROUPS) {
            return false;
        }
        if (chatArea != null && mouseX >= chatArea[0] && mouseX < chatArea[2] && mouseY >= chatArea[1]
                && mouseY < chatArea[3]) {
            chatScroll = Math.clamp(chatScroll + (int) (deltaY * (font.lineHeight + 2) * 3), 0, chatMax);
            return true;
        }
        return false;
    }

    @Override
    protected boolean tabKeyPressed(Tab tab, KeyEvent event) {
        if (tab != Tab.GROUPS) {
            return false;
        }
        if (renaming != null) {
            if (event.isEscape()) {
                finishRename(false);
                return true;
            }
            if (event.isConfirmation()) {
                finishRename(true);
                return true;
            }
        }
        if (nicknaming != null) {
            if (event.isEscape()) {
                finishNickname(false);
                return true;
            }
            if (event.isConfirmation()) {
                finishNickname(true);
                return true;
            }
        }
        if (event.isConfirmation()) {
            if (chatBox.isFocused() && chatFor != null && settingsFor == null) {
                Group g = Groups.get(chatFor);
                if (g != null) {
                    sendChat(g);
                }
                return true;
            }
        }
        if (event.isEscape() && settingsFor != null) {
            settingsFor = null;
            return true;
        }
        if (event.isEscape() && chatFor != null) {
            chatFor = null;
            setFocused(null);
            return true;
        }
        return false;
    }

    // -------------------------------------------------------- settings page

    private void drawSettings(Body body, Group g) {
        boolean owner = g.ownedBy(Groups.self());
        int top = body.y() - 4;
        drawIconButton(body, body.x(), top, BACK, COG_SIZE, MenuControls.Tone.PLAIN, () -> settingsFor = null);
        tipFor(body, body.x(), top, RelayLang.text("relay.groups.back"));
        // Leave, a red button at the far end of the header.
        Component leave = RelayLang.text("relay.groups.leave");
        int leaveLeft = body.right() - SporeTheme.CARD_PADDING - iconButtonWidth(body, COG_SIZE, leave);
        drawIconButton(body, leaveLeft, top, LEAVE, COG_SIZE, leave, MenuControls.Tone.DANGER,
                () -> askToLeave(g));
        // The name, and the server in brackets after it, level with the middle of the buttons.
        int textY = top + (SQUARE - 8) / 2;
        int nameLeft = body.x() + SQUARE + 8;
        body.graphics().text(body.font(), Component.literal(g.name), nameLeft, textY, SporeTheme.TITLE_COLOR,
                false);
        int serverLeft = nameLeft + body.font().width(g.name) + 4;
        String server = "(" + g.serverHeading() + ")";
        // A long address is cut short of the button.
        int room = leaveLeft - 6 - serverLeft;
        if (body.font().width(server) > room) {
            server = body.font().plainSubstrByWidth(server, Math.max(room - body.font().width("...)"), 0)) + "...)";
        }
        body.graphics().text(body.font(), Component.literal(server), serverLeft, textY, SporeTheme.MUTED_COLOR,
                false);
        body.advance(SporeTheme.ROW_HEIGHT + 6);

        // The group's settings are the owner's to see and change; no one else is shown them.
        if (owner) {
            body.section(RelayLang.text("relay.groups.settings"));
            body.toggle(RelayLang.text("relay.groups.settings.sharing"), g.sharing, true,
                    RelayLang.text("relay.groups.settings.sharing.desc"), on -> Groups.setSharing(g, on));
            // Shown inverted: on blocks members' invites, so a new group starts with it off.
            body.toggle(RelayLang.text("relay.groups.settings.invites"), !g.invites, true,
                    RelayLang.text("relay.groups.settings.invites.desc"), on -> Groups.setInvites(g, !on));
        }

        // This player's own, which no one else sees; the whole group is muted from the chat's header.
        TeamConfig.GroupPrefs prefs = config.prefs(g.id);

        // Invites still waiting on an answer; new ones are sent from the chat's header.
        if (!g.invited.isEmpty()) {
            body.section(RelayLang.text("relay.groups.settings.invited"));
            for (Group.Member m : g.invited) {
                UUID id = safe(m);
                if (body.rowHovered()) {
                    body.highlightRow();
                }
                int end = MenuControls.drawFaceAndName(body.graphics(), body.font(), id, m.name, body.x(),
                        body.y(), SporeTheme.LABEL_COLOR, false);
                body.graphics().text(body.font(), RelayLang.text("relay.groups.invited"), end + 6, body.y(),
                        SporeTheme.MUTED_COLOR, false);
                if (owner) {
                    MenuControls.drawDangerText(body, RelayLang.text("relay.groups.invite.cancel"),
                            () -> Groups.uninvite(g, id));
                }
                body.advance(SporeTheme.ROW_HEIGHT);
            }
        }

        // "Members", then the person from the group cards and how many there are.
        Component members = RelayLang.text("relay.groups.members");
        body.section(members);
        int headingY = body.y() - body.font().lineHeight - 10;
        int iconX = body.x() + body.font().width(members) + 6;
        body.graphics().blit(GuiPipeline.TEXTURED, MEMBERS, iconX, headingY - 1, 0, 0, ICON, ICON, ICON, ICON,
                SporeTheme.TITLE_COLOR);
        body.graphics().text(body.font(), Component.literal(String.valueOf(g.members.size())), iconX + ICON + 3,
                headingY, SporeTheme.TITLE_COLOR);
        body.columnHeading(RelayLang.text("relay.config.column.alerts"), 0, 2);
        body.columnHeading(RelayLang.text("relay.config.column.visibility"), 1, 2);
        body.endHeadings();
        Set<UUID> online = Groups.online(g.id);
        for (Group.Member m : ordered(g, online)) {
            UUID id = safe(m);
            if (body.rowHovered()) {
                body.highlightRow();
            }
            if (id != null && !id.equals(Groups.self())) {
                // The trust list decides for anyone it has an entry for, so its switches stand in
                // here, greyed: changing them is done there.
                TrustEntry entry = config.trustEntry(id);
                boolean muted = entry != null ? entry.mutePings : prefs.muted || config.memberMuted(g, m.id);
                boolean sharing = entry != null ? !entry.hidden : g.sharing && !config.memberHidden(g, m.id);
                body.columnSwitch(0, 2, muted, entry == null && !prefs.muted, on -> {
                    config.toggleMemberMuted(g, m.id);
                    saveAndSync();
                });
                body.columnSwitch(1, 2, sharing, entry == null && g.sharing, on -> {
                    config.toggleMemberHidden(g, m.id);
                    saveAndSync();
                });
            }
            boolean on = online.contains(id);
            int end;
            if (editingNick(g, m)) {
                MenuControls.drawFace(body.graphics(), id, body.x(), body.y());
                int boxX = body.x() + 20;
                int boxTop = body.y() - 4;
                nickBox.place(body.graphics(), boxX, boxTop, 130, body.viewTop(), body.viewBottom(),
                        nickBox.isFocused());
                body.addZone(new Zone(boxX, boxTop, boxX + 130, boxTop + SporeTheme.CONTROL_H,
                        () -> setFocused(nickBox.widget()), CursorTypes.IBEAM));
                end = boxX + 130;
            } else {
                end = drawName(body, g, id, m, body.x(), body.y(), on);
            }
            String tag = id != null && id.equals(Groups.self()) ? "relay.groups.you"
                    : (m.id.equals(g.owner) ? "relay.groups.owner" : null);
            if (tag != null) {
                body.graphics().text(body.font(), RelayLang.text(tag), end + 6, body.y(),
                        SporeTheme.MUTED_COLOR, false);
            }
            if (id != null && !id.equals(Groups.self())) {
                hits.add(new Hit(body.x(), body.y() - 5, body.columnX(0, 2) - 4,
                        body.y() + SporeTheme.ROW_HEIGHT - 5, () -> openMemberMenu(g, m, owner), null));
            }
            body.advance(SporeTheme.ROW_HEIGHT);
        }
    }

    private void invite(Group g, String name) {
        if (g != null) {
            resolve(g.server, name, (id, found) -> Groups.invite(g, id, found), () -> { });
        }
    }

    private static UUID safe(Group.Member m) {
        try {
            return m.uuid();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
