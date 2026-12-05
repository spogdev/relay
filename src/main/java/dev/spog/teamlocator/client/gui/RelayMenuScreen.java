package dev.spog.teamlocator.client.gui;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import dev.spog.spore.ui.screen.SporeConfigScreen;
import dev.spog.spore.ui.screen.SporeTab;
import dev.spog.spore.ui.screen.Tooltips;
import dev.spog.spore.ui.screen.Zone;
import dev.spog.spore.ui.theme.SporeDraw;
import dev.spog.spore.ui.theme.SporeTheme;
import dev.spog.spore.ui.widget.SporeTextBox;
import dev.spog.teamlocator.TeamLocatorConstants;
import dev.spog.teamlocator.client.RelayLang;
import dev.spog.teamlocator.client.TeamLocatorClient;
import dev.spog.teamlocator.client.config.TeamConfig;
import dev.spog.teamlocator.client.config.TrustEntry;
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
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The Relay menu: the trust list and the player's groups, in a popup over the game.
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
        TRUST("relay.menu.tab.trust"),
        GROUPS("relay.menu.tab.groups"),
        INVITES("relay.menu.tab.invites");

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
    private static final Identifier BACK =
            Identifier.fromNamespaceAndPath(TeamLocatorConstants.MOD_ID, "textures/back.png");
    /** How long a line at the top of the Groups tab stays. */
    private static final long STATUS_MILLIS = 4000;

    private final TeamConfig config;
    /** Opened from the multiplayer screen: every group, under its server, and no new ones. */
    private final boolean everyServer;
    private final TrustListPanel trust;
    private final SporeTextBox createName;
    private final SporeTextBox inviteName;
    private final SporeTextBox renameBox;
    private final SporeTextBox nickBox;
    private final SporeTextBox chatBox;

    /** The group whose chat is showing, or null for the list. */
    private String chatFor;
    /** How far the chat is scrolled back from its newest line, in pixels. */
    private int chatScroll;
    /** The chat window, for the scroll wheel, and how far back it can go. */
    private int[] chatArea;
    private int chatMax;
    /** How far the invites are scrolled, the box they scroll in, and how far they can go. */
    private int invitesScroll;
    private int[] invitesArea;
    private int invitesMax;

    /** The face under the pointer this frame, for its name above it: the name, its middle and its top. */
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

    /** The last thing to tell the player on the Groups tab, and its colour. */
    private Component status;
    private int statusColor;
    private long statusUntil;

    public RelayMenuScreen(Screen parent, TeamConfig config, boolean everyServer, Tab initial) {
        super(parent, RelayLang.text("relay.menu.title"), Tab.values(), initial);
        this.config = config;
        this.everyServer = everyServer;
        var font = Minecraft.getInstance().font;
        trust = new TrustListPanel(config, this::setFocused);
        createName = new SporeTextBox(font, 130, RelayLang.text("relay.groups.new.hint"), v -> {
        });
        createName.setMaxLength(24);
        createName.setHint(RelayLang.text("relay.groups.new.hint"));
        inviteName = new SporeTextBox(font, 130, RelayLang.text("relay.groups.invite"), v -> {
        });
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
        register(trust.nameInput());
        register(createName);
        register(inviteName);
        register(renameBox);
        register(nickBox);
        register(chatBox);
    }

    @Override
    protected int maxPanelWidth() {
        return everyServer ? Integer.MAX_VALUE : POPUP_WIDTH;
    }

    @Override
    protected int maxPanelHeight() {
        return everyServer ? Integer.MAX_VALUE : POPUP_HEIGHT;
    }

    /** Solid, so the world behind the popup does not show through its rows. */
    @Override
    protected int panelFill() {
        return 0xFF12171E;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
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

    @Override
    protected void onTabChanged(Tab tab) {
        settingsFor = null;
        chatFor = null;
        renaming = null;
        nicknaming = null;
    }

    @Override
    protected void drawTab(Body body, Tab tab) {
        hits.clear();
        chatArea = null;
        faceTip = null;
        switch (tab) {
            case TRUST -> trust.draw(body);
            case INVITES -> drawInvites(body);
            case GROUPS -> {
                String error = Groups.takeError();
                if (error != null) {
                    say(RelayLang.text(error), SporeTheme.DANGER_TEXT);
                }
                Group open = settingsFor != null ? Groups.get(settingsFor) : null;
                Group chat = chatFor != null ? Groups.get(chatFor) : null;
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

    private void say(Component text, int color) {
        status = text;
        statusColor = color;
        statusUntil = Util.getMillis() + STATUS_MILLIS;
    }

    /** The line at the top of the tab, until it has been up long enough to be read. */
    private void drawStatus(Body body) {
        if (status == null || Util.getMillis() > statusUntil) {
            status = null;
            return;
        }
        body.graphics().text(body.font(), status, body.x(), body.y(), statusColor, false);
        body.advance(body.font().lineHeight + 8);
    }

    // ------------------------------------------------------------ the cards

    private void drawGroups(Body body) {
        // How far the page is scrolled: the body starts CARD_PADDING below the view's top when
        // it is not, and this is the first thing on the page.
        int scroll = body.viewTop() + SporeTheme.CARD_PADDING - body.y();
        drawStatus(body);

        if (everyServer) {
            Map<String, List<Group>> byServer = Groups.byServer();
            if (byServer.isEmpty()) {
                body.section(RelayLang.text("relay.groups.section"));
                drawCards(body, List.of(), scroll, RelayLang.text("relay.groups.none_anywhere"));
                return;
            }
            byServer.forEach((server, groups) -> {
                // The server's name as the group's owner had it, over its address.
                Group first = groups.get(0);
                String address = first.serverHeading();
                String title = first.label != null && !first.label.isBlank() ? first.label : address;
                body.section(Component.literal(title), title.equals(address) ? null : Component.literal(address));
                drawCards(body, groups, -1, null);
            });
            return;
        }

        String scope = TeamConfig.currentRelayScope();
        body.section(RelayLang.text("relay.groups.section.here"));
        if (scope == null || "singleplayer".equals(scope)) {
            body.label(RelayLang.text("relay.groups.no_server"));
            return;
        }
        drawCreateButton(body);
        drawCards(body, Groups.here(), scroll, RelayLang.text("relay.groups.none_here"));
    }

    /** Create, at the right end of the heading just drawn, centred on its text. */
    private void drawCreateButton(Body body) {
        // section() left the row a line and 10px under the heading's top.
        int headingTop = body.y() - body.font().lineHeight - 10;
        int width = 70;
        int top = headingTop + 4 - SporeTheme.CONTROL_H / 2;
        TrustListPanel.drawButton(body, body.controlX(width), top, width, RelayLang.text("relay.groups.create"),
                TrustListPanel.Tone.GO, () -> prompt(RelayLang.text("relay.groups.create.prompt"), createName,
                        RelayLang.text("relay.groups.create"), this::createGroup));
    }

    /**
     * The invites, a card each in a dark box that fills the rest of the page, so the page never
     * scrolls; the box scrolls under the wheel instead when there are more than fit.
     */
    private void drawInvites(Body body) {
        GuiGraphicsExtractor gfx = body.graphics();
        var font = body.font();
        List<Groups.Invite> invites = Groups.invites();
        body.section(RelayLang.text("relay.groups.invites"));
        int boxTop = body.y() - 10 + SporeTheme.CARD_PADDING;
        int boxLeft = body.x();
        int boxRight = body.right() - SporeTheme.CARD_PADDING;
        int boxBottom = body.viewBottom() - 6;
        SporeDraw.roundedPanel(gfx, boxLeft, boxTop, boxRight, boxBottom, SporeTheme.PANEL_RADIUS,
                CARDS_BOX_FILL, SporeTheme.CARD_BORDER);
        invitesArea = new int[] {boxLeft, boxTop, boxRight, boxBottom};
        if (invites.isEmpty()) {
            invitesScroll = 0;
            invitesMax = 0;
            Component none = RelayLang.text("relay.groups.invites.none");
            gfx.text(font, none, (boxLeft + boxRight - font.width(none)) / 2, (boxTop + boxBottom) / 2 - 4,
                    SporeTheme.MUTED_COLOR, false);
        } else {
            int inner = invites.size() * ROW_H + (invites.size() - 1) * ROW_GAP;
            int view = boxBottom - boxTop - 2 * CARDS_BOX_PAD;
            invitesMax = Math.max(0, inner - view);
            invitesScroll = Math.clamp(invitesScroll, 0, invitesMax);
            int clipTop = boxTop + 1;
            int clipBottom = boxBottom - 1;
            gfx.enableScissor(boxLeft + 1, clipTop, boxRight - 1, clipBottom);
            int top = boxTop + CARDS_BOX_PAD - invitesScroll;
            int cardRight = boxRight - CARDS_BOX_PAD - (invitesMax > 0 ? 6 : 0);
            for (Groups.Invite invite : invites) {
                if (top + ROW_H > clipTop && top < clipBottom) {
                    drawInvite(body, invite, boxLeft + CARDS_BOX_PAD, top, cardRight, clipTop, clipBottom);
                }
                top += ROW_H + ROW_GAP;
            }
            gfx.disableScissor();
            if (invitesMax > 0) {
                SporeDraw.scrollbar(gfx, boxRight - 5, boxTop + 3, boxBottom - boxTop - 6, view, inner,
                        invitesScroll);
            }
        }
        body.advance(boxBottom - body.y() - SporeTheme.CARD_PADDING);
    }

    /**
     * One invite's card: the inviter's face, the group's name, who sent it and from where, and a
     * square tick and cross at the right end. Clicks only count inside {@code clipTop..clipBottom}.
     */
    private void drawInvite(Body body, Groups.Invite invite, int left, int top, int right, int clipTop,
                            int clipBottom) {
        GuiGraphicsExtractor gfx = body.graphics();
        var font = body.font();
        int bottom = top + ROW_H;
        SporeDraw.roundedPanel(gfx, left, top, right, bottom, SporeTheme.PANEL_RADIUS, CARD_FILL,
                SporeTheme.CARD_BORDER);
        int mid = top + ROW_H / 2;
        int x = left + 6;
        TrustListPanel.drawFace(gfx, invite.fromUuid(), x, mid - 4);
        x += FACE + 6;

        int acceptLeft = right - 6 - SQUARE;
        int declineLeft = acceptLeft - 4 - SQUARE;
        int buttonTop = mid - SQUARE / 2;
        boolean clickable = buttonTop >= clipTop && buttonTop + SQUARE <= clipBottom;
        // Half out of the box, a card's buttons are drawn the same but do nothing, so no click
        // lands past the box's edge.
        drawIconButton(body, declineLeft, buttonTop, REJECT, MARK, TrustListPanel.Tone.DANGER,
                clickable ? () -> Groups.answer(invite, false) : () -> { });
        drawIconButton(body, acceptLeft, buttonTop, ACCEPT, MARK, TrustListPanel.Tone.GO,
                clickable ? () -> Groups.answer(invite, true) : () -> { });

        int textY = mid - 4;
        String name = SporeDraw.trim(font, invite.name(), (declineLeft - 8 - x) / 2);
        gfx.text(font, Component.literal(name), x, textY, SporeTheme.TITLE_COLOR, false);
        int end = x + font.width(name) + 6;
        String detail = RelayLang.text("relay.groups.invite.from", invite.from(), Groups.address(invite.server()))
                .getString();
        gfx.text(font, font.plainSubstrByWidth(detail, Math.max(declineLeft - 8 - end, 0)), end, textY,
                SporeTheme.MUTED_COLOR, false);
    }

    /**
     * A square button in {@code tone} with a white icon of {@code size} in its middle, tinted the
     * tone's text colour, or for a plain button the labels' colour, brighter under the pointer.
     */
    private static void drawIconButton(Body body, int x, int top, Identifier icon, int size,
                                       TrustListPanel.Tone tone, Runnable run) {
        drawIconButton(body, x, top, icon, size, null, tone, run);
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
                                       TrustListPanel.Tone tone, Runnable run) {
        int width = iconButtonWidth(body, size, label);
        TrustListPanel.drawButton(body, x, top, width, Component.empty(), tone, run);
        boolean hovered = SporeDraw.inside(body.mouseX(), body.mouseY(), x, top, width, SQUARE);
        int tint = switch (tone) {
            case GO -> ONLINE_DOT;
            case DANGER -> MARK_RED;
            case PLAIN -> hovered ? SporeTheme.TITLE_COLOR : SporeTheme.LABEL_COLOR;
        };
        int iconX = label == null ? x + (SQUARE - size) / 2 : x + 6;
        body.graphics().blit(RenderPipelines.GUI_TEXTURED, icon, iconX, top + (SQUARE - size) / 2,
                0, 0, size, size, size, size, tint);
        if (label != null) {
            body.graphics().text(body.font(), label, iconX + size + 4, top + (SQUARE - 8) / 2, tint, false);
        }
    }

    private void createGroup(String name) {
        Groups.create(name);
        say(RelayLang.text("relay.groups.created", name), SporeTheme.MUTED_COLOR);
    }

    /** Opens the Create popup, for the client gametest. */
    public void openCreateForTest() {
        prompt(RelayLang.text("relay.groups.create.prompt"), createName, RelayLang.text("relay.groups.create"),
                this::createGroup);
    }

    /**
     * The groups under a heading, a row each, in a dark box. The box's top is as far below the
     * heading's text as that text is below the top of the panel, so the two spacings match.
     */
    private void drawCards(Body body, List<Group> groups, int scroll, Component empty) {
        // section() leaves the row a line and 10px below the heading's top; the box goes a line
        // and CARD_PADDING below it, CARD_PADDING being where the body's first text sits.
        int boxTop = body.y() - 10 + SporeTheme.CARD_PADDING;
        int boxLeft = body.x();
        int boxRight = body.right() - SporeTheme.CARD_PADDING;
        int inner = Math.max(0, groups.size() * ROW_H + (groups.size() - 1) * ROW_GAP);
        int boxBottom = boxTop + 2 * CARDS_BOX_PAD + inner;
        // With a scroll given, the box reaches down to the foot of the view, as the invites'
        // does, until there are more cards than fit; then it ends after them and the page
        // scrolls. The view's foot is taken unscrolled, so scrolling cannot change which.
        int fillBottom = scroll >= 0 ? body.viewBottom() - 6 - scroll : Integer.MIN_VALUE;
        boolean fills = boxBottom <= fillBottom;
        if (fills) {
            boxBottom = fillBottom;
        }
        GuiGraphicsExtractor gfx = body.graphics();
        SporeDraw.roundedPanel(gfx, boxLeft, boxTop, boxRight, boxBottom, SporeTheme.PANEL_RADIUS,
                CARDS_BOX_FILL, SporeTheme.CARD_BORDER);
        if (groups.isEmpty() && empty != null) {
            var font = body.font();
            gfx.text(font, empty, (boxLeft + boxRight - font.width(empty)) / 2, (boxTop + boxBottom) / 2 - 4,
                    SporeTheme.MUTED_COLOR, false);
        }
        int top = boxTop + CARDS_BOX_PAD;
        for (Group g : groups) {
            drawRow(body, g, boxLeft + CARDS_BOX_PAD, top, boxRight - CARDS_BOX_PAD);
            top += ROW_H + ROW_GAP;
        }
        if (scroll < 0) {
            // One of several boxes: the next heading follows 10px below.
            body.advance(boxBottom + 10 - body.y());
        } else {
            // The page's last box. Filling, the page ends exactly at the view's foot and does not
            // scroll; otherwise it ends the same 6px below the box, reached by scrolling.
            body.advance(boxBottom - body.y() - SporeTheme.CARD_PADDING + (fills ? 0 : 6));
        }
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
        SporeDraw.roundedPanel(gfx, left, top, right, bottom, SporeTheme.PANEL_RADIUS, CARD_FILL,
                hovered ? SporeTheme.CONTROL_BORDER_ACTIVE : SporeTheme.CARD_BORDER);
        if (hovered) {
            gfx.fill(left + 1, top + 1, right - 1, bottom - 1, SporeTheme.ROW_HOVER);
        }
        int zoneTop = Math.max(top, body.viewTop());
        int zoneBottom = Math.min(bottom, body.viewBottom());
        if (zoneBottom > zoneTop) {
            body.addZone(new Zone(left, zoneTop, right, zoneBottom, TrustListPanel.clicking(() -> openChat(g)),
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
        gfx.blit(RenderPipelines.GUI_TEXTURED, MEMBERS, px, nameTop + (SporeTheme.CONTROL_H - ICON) / 2, 0, 0,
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
            TrustListPanel.drawFace(gfx, id, x, textY);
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
        if (tab == Tab.GROUPS && faceTip != null) {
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

        drawIconButton(body, left, top, BACK, COG_SIZE, TrustListPanel.Tone.PLAIN, () -> {
            finishRename(true);
            chatFor = null;
        });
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
        drawIconButton(body, cogLeft, top, COG, COG_SIZE, TrustListPanel.Tone.PLAIN, () -> {
            finishRename(true);
            settingsFor = g.id;
        });
        boolean muted = config.prefs(g.id).muted;
        int muteLeft = cogLeft - 4 - SQUARE;
        drawIconButton(body, muteLeft, top, muted ? SOUND_OFF : SOUND_ON, COG_SIZE, TrustListPanel.Tone.PLAIN,
                () -> toggleGroupMute(g));
        body.tooltipFor(muteLeft, top, muteLeft + SQUARE, top + SQUARE,
                RelayLang.text(muted ? "relay.groups.chat.unmute" : "relay.groups.chat.mute"));
        body.advance(SporeTheme.CONTROL_H + 8);
        drawStatus(body);

        // The bar at the foot, then the window filling what is left between.
        int bottom = body.viewBottom() - 6;
        int barTop = bottom - SporeTheme.CONTROL_H - 8;
        int windowTop = body.y() - 4;
        int windowBottom = barTop - 6;
        drawMessages(body, g, left, windowTop, right, windowBottom);

        SporeDraw.roundedPanel(gfx, left, barTop, right, bottom, SporeTheme.PANEL_RADIUS, CARD_FILL,
                SporeTheme.CARD_BORDER);
        int sendW = 60;
        int sendX = right - 4 - sendW;
        int boxX = left + 4;
        int boxW = sendX - 4 - boxX;
        chatBox.place(gfx, boxX, barTop + 4, boxW, body.viewTop(), body.viewBottom(), chatBox.isFocused());
        body.addZone(new Zone(boxX, barTop + 4, boxX + boxW, barTop + 4 + SporeTheme.CONTROL_H,
                () -> setFocused(chatBox.widget()), CursorTypes.IBEAM));
        TrustListPanel.drawButton(body, sendX, barTop + 4, sendW, RelayLang.text("relay.groups.chat.send"),
                TrustListPanel.Tone.GO, () -> sendChat(g));
        // No further than the page's own top padding short of the bar's foot, so the page is
        // exactly as tall as the view and never scrolls.
        body.advance(bottom - body.y() - SporeTheme.CARD_PADDING);
    }

    /** The messages, wrapped to the window and scrolled from the newest. */
    private void drawMessages(Body body, Group g, int left, int top, int right, int bottom) {
        GuiGraphicsExtractor gfx = body.graphics();
        var font = body.font();
        SporeDraw.roundedPanel(gfx, left, top, right, bottom, SporeTheme.PANEL_RADIUS, CARDS_BOX_FILL,
                SporeTheme.CARD_BORDER);
        List<Groups.ChatLine> chat = Groups.chat(g.id);
        boolean loading = Groups.chatLoading(g.id);
        if (chat.isEmpty()) {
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
                            Component.literal("  " + line.text()).withColor(SporeTheme.LABEL_COLOR))
                    : ((net.minecraft.network.chat.MutableComponent) text).append(
                            Component.literal(" " + Groups.systemText(line.kind())).withColor(SporeTheme.MUTED_COLOR));
            List<net.minecraft.util.FormattedCharSequence> split = font.split(text, wrap);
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
        int clipTop = Math.max(top + 1, body.viewTop());
        int clipBottom = Math.min(bottom - 1, body.viewBottom());
        if (clipBottom > clipTop) {
            gfx.enableScissor(left + 1, clipTop, right - 1, clipBottom);
            int y = innerBottom - total + chatScroll;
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
                    gfx.text(font, lines.get(i), x, textY, SporeTheme.LABEL_COLOR, false);
                }
                y += h;
            }
            gfx.disableScissor();
        }
        SporeDraw.scrollbar(gfx, right - 5, top + 3, bottom - top - 6, view, total, chatMax - chatScroll);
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
        gfx.blit(RenderPipelines.GUI_TEXTURED, icon, x, y, 0, 0, ICON, ICON, ICON, ICON);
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

    private static void flip(Set<String> set, String id) {
        if (!set.remove(id)) {
            set.add(id);
        }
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
            items.add(new MenuItem(RelayLang.text("relay.groups.menu.transfer"), true, () ->
                    confirm(RelayLang.text("relay.groups.transfer.confirm", m.name, g.name),
                            RelayLang.text("relay.groups.transfer"), () -> Groups.transfer(g, id))));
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
    private int drawName(Body body, UUID id, Group.Member m, int x, int y, boolean on) {
        int color = on ? SporeTheme.TITLE_COLOR : SporeTheme.MUTED_COLOR;
        String nick = config.nicknames.get(m.id);
        return nick != null && !nick.isBlank()
                ? TrustListPanel.drawFaceAndLabel(body.graphics(), body.font(), id, nick, x, y, color)
                : TrustListPanel.drawFaceAndName(body.graphics(), body.font(), id, m.name, x, y, color);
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
        if (tab == Tab.INVITES) {
            if (invitesArea != null && mouseX >= invitesArea[0] && mouseX < invitesArea[2]
                    && mouseY >= invitesArea[1] && mouseY < invitesArea[3]) {
                invitesScroll = Math.clamp(invitesScroll - (int) (deltaY * (ROW_H + ROW_GAP)), 0, invitesMax);
                return true;
            }
            return false;
        }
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
            if (inviteName.isFocused() && settingsFor != null) {
                Group g = Groups.get(settingsFor);
                if (g != null) {
                    invite(g);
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
        drawIconButton(body, body.x(), top, BACK, COG_SIZE, TrustListPanel.Tone.PLAIN, () -> settingsFor = null);
        // The name and the server level with the middle of the back button.
        int textY = top + (SQUARE - 8) / 2;
        body.graphics().text(body.font(), Component.literal(g.name), body.x() + SQUARE + 8, textY,
                SporeTheme.TITLE_COLOR, false);
        body.graphics().text(body.font(), Component.literal(g.serverHeading()),
                body.right() - SporeTheme.CARD_PADDING - body.font().width(g.serverHeading()), textY,
                SporeTheme.MUTED_COLOR, false);
        body.advance(SporeTheme.ROW_HEIGHT + 6);
        drawStatus(body);

        // The group's settings are the owner's to see and change; no one else is shown them.
        if (owner) {
            body.section(RelayLang.text("relay.groups.settings"));
            body.toggle(RelayLang.text("relay.groups.settings.sharing"), g.sharing, true,
                    RelayLang.text("relay.groups.settings.sharing.desc"), on -> Groups.setSharing(g, on));
            body.toggle(RelayLang.text("relay.groups.settings.invites"), g.invites, true,
                    RelayLang.text("relay.groups.settings.invites.desc"), on -> Groups.setInvites(g, on));
        }

        // This player's own, which no one else sees; the whole group is muted from the chat's header.
        TeamConfig.GroupPrefs prefs = config.prefs(g.id);

        if (owner || g.invites) {
            body.section(RelayLang.text("relay.groups.invite"));
            body.hoverControlRow();
            body.graphics().text(body.font(), RelayLang.text("relay.groups.invite.player"), body.x(),
                    body.controlLabelY(), SporeTheme.LABEL_COLOR);
            int boxX = body.controlX(130 + 5 + 65);
            int rowTop = body.y() - 4;
            inviteName.place(body.graphics(), boxX, rowTop, 130, body.viewTop(), body.viewBottom(),
                    inviteName.isFocused());
            body.addZone(new Zone(boxX, rowTop, boxX + 130, rowTop + SporeTheme.CONTROL_H,
                    () -> setFocused(inviteName.widget()), CursorTypes.IBEAM));
            TrustListPanel.drawButton(body, boxX + 135, rowTop, 65, RelayLang.text("relay.groups.invite.send"),
                    false, () -> invite(g));
            body.advance(SporeTheme.ROW_HEIGHT + 4);
            for (Group.Member m : g.invited) {
                UUID id = safe(m);
                if (body.rowHovered()) {
                    body.highlightRow();
                }
                int end = TrustListPanel.drawFaceAndName(body.graphics(), body.font(), id, m.name, body.x(),
                        body.y(), SporeTheme.LABEL_COLOR);
                body.graphics().text(body.font(), RelayLang.text("relay.groups.invited"), end + 6, body.y(),
                        SporeTheme.MUTED_COLOR, false);
                if (owner) {
                    TrustListPanel.drawButton(body, body.controlX(70), body.y() - 4, 70,
                            RelayLang.text("relay.groups.invite.cancel"), true, () -> Groups.uninvite(g, id));
                }
                body.advance(SporeTheme.ROW_HEIGHT);
            }
        }

        // "Members", then the person from the group cards and how many there are.
        Component members = RelayLang.text("relay.groups.members");
        body.section(members);
        int headingY = body.y() - body.font().lineHeight - 10;
        int iconX = body.x() + body.font().width(members) + 6;
        body.graphics().blit(RenderPipelines.GUI_TEXTURED, MEMBERS, iconX, headingY - 1, 0, 0, ICON, ICON, ICON, ICON,
                SporeTheme.TITLE_COLOR);
        body.graphics().text(body.font(), Component.literal(String.valueOf(g.members.size())), iconX + ICON + 3,
                headingY, SporeTheme.TITLE_COLOR);
        body.columnHeading(RelayLang.text("relay.config.column.alerts"), 0, 2);
        body.columnHeading(RelayLang.text("relay.config.column.visibility"), 1, 2);
        body.endHeadings();
        Set<UUID> online = Groups.online(g.id);
        TeamConfig.TrustList trustList = config.activeList();
        for (Group.Member m : ordered(g, online)) {
            UUID id = safe(m);
            if (body.rowHovered()) {
                body.highlightRow();
            }
            if (id != null && !id.equals(Groups.self())) {
                // The trust list decides for anyone it has an entry for, so its switches stand in
                // here, greyed: changing them is done there.
                TrustEntry entry = trustList != null ? TeamConfig.entryIn(trustList, id) : null;
                boolean muted = entry != null ? entry.mutePings : prefs.muted || prefs.mutedMembers.contains(m.id);
                boolean sharing = entry != null ? !entry.hidden : g.sharing && !prefs.hiddenMembers.contains(m.id);
                body.columnSwitch(0, 2, muted, entry == null && !prefs.muted, on -> {
                    flip(prefs.mutedMembers, m.id);
                    saveAndSync();
                });
                body.columnSwitch(1, 2, sharing, entry == null && g.sharing, on -> {
                    flip(prefs.hiddenMembers, m.id);
                    saveAndSync();
                });
            }
            boolean on = online.contains(id);
            int end;
            if (editingNick(g, m)) {
                TrustListPanel.drawFace(body.graphics(), id, body.x(), body.y());
                int boxX = body.x() + 20;
                int boxTop = body.y() - 4;
                nickBox.place(body.graphics(), boxX, boxTop, 130, body.viewTop(), body.viewBottom(),
                        nickBox.isFocused());
                body.addZone(new Zone(boxX, boxTop, boxX + 130, boxTop + SporeTheme.CONTROL_H,
                        () -> setFocused(nickBox.widget()), CursorTypes.IBEAM));
                end = boxX + 130;
            } else {
                end = drawName(body, id, m, body.x(), body.y(), on);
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
        // Leave, a red button in the middle at the foot, a little clear of the last member.
        body.advance(12);
        int leaveTop = body.y() - 4;
        Component leave = RelayLang.text("relay.groups.leave");
        int leaveLeft = (body.x() + body.right() - SporeTheme.CARD_PADDING - iconButtonWidth(body, COG_SIZE, leave)) / 2;
        drawIconButton(body, leaveLeft, leaveTop, LEAVE, COG_SIZE, leave, TrustListPanel.Tone.DANGER,
                () -> askToLeave(g));
        body.advance(SQUARE + 4);
    }

    private void invite(Group g) {
        String typed = inviteName.value().trim();
        if (typed.isEmpty()) {
            setFocused(inviteName.widget());
            return;
        }
        PlayerInfo listed = Minecraft.getInstance().getConnection() != null
                ? Minecraft.getInstance().getConnection().getPlayerInfo(typed) : null;
        if (listed != null) {
            Groups.invite(g, listed.getProfile().id(), listed.getProfile().name());
            inviteName.setValue("");
            say(RelayLang.text("relay.groups.invite.sent", listed.getProfile().name()), SporeTheme.MUTED_COLOR);
            return;
        }
        say(RelayLang.text("relay.config.lookup_pending", typed), SporeTheme.MUTED_COLOR);
        NameLookup.resolve(typed).whenComplete((resolved, err) -> Minecraft.getInstance().execute(() -> {
            if (resolved == null) {
                say(RelayLang.text("relay.config.lookup_failed", typed), SporeTheme.DANGER_TEXT);
                return;
            }
            Groups.invite(g, resolved.id(), resolved.name());
            inviteName.setValue("");
            say(RelayLang.text("relay.groups.invite.sent", resolved.name()), SporeTheme.MUTED_COLOR);
        }));
    }

    private static UUID safe(Group.Member m) {
        try {
            return m.uuid();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
