package dev.spog.teamlocator.client.gui;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import dev.spog.spore.ui.screen.SporeConfigScreen;
import dev.spog.spore.ui.screen.SporeTab;
import dev.spog.spore.ui.screen.Zone;
import dev.spog.spore.ui.theme.SporeDraw;
import dev.spog.spore.ui.theme.SporeTheme;
import dev.spog.spore.ui.widget.SporeSwitch;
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
import java.util.HashMap;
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
 * <p>Each group is a card: its name, how many members are on its server now, a scrolling list of
 * members with Mute and Sharing switches, and Mute and Leave at its foot. The cog by the online
 * count opens the group's settings; a double click on the name renames it, for its owner; and a
 * right click on a member gives a nickname, hands the group on, or kicks.
 */
@Environment(EnvType.CLIENT)
public class RelayMenuScreen extends SporeConfigScreen<RelayMenuScreen.Tab> {
    public enum Tab implements SporeTab {
        TRUST("relay.menu.tab.trust"),
        GROUPS("relay.menu.tab.groups");

        private final String key;

        Tab(String key) {
            this.key = key;
        }

        @Override
        public String title() {
            return RelayLang.text(key).getString();
        }
    }

    private static final int POPUP_WIDTH = 460;
    private static final int POPUP_HEIGHT = 396;

    private static final int CARD_HEADER = 28;
    /** The strip under the header naming the two switch columns. */
    private static final int CARD_HEADINGS = 12;
    private static final int MEMBER_ROW = 18;
    private static final int VISIBLE_MEMBERS = 4;
    private static final int CARD_FOOTER = 28;
    private static final int CARD_GAP = 10;
    /** The dark box the cards sit in: its fill, and how far the cards sit inside its edge. */
    private static final int CARDS_BOX_FILL = 0xFF0B0F14;
    private static final int CARDS_BOX_PAD = 8;
    /**
     * A card's fill: the theme's translucent card fill as it looked over the panel, made solid so
     * the dark box behind does not darken it.
     */
    private static final int CARD_FILL = 0xFF13181F;
    private static final int ONLINE_DOT = 0xFF55E05A;
    private static final Identifier COG =
            Identifier.fromNamespaceAndPath(TeamLocatorConstants.MOD_ID, "textures/cog.png");
    private static final int COG_SIZE = 16;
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

    /** The group whose settings page is showing, or null for the cards. */
    private String settingsFor;
    /** The group whose name is being edited, or null. */
    private String renaming;
    /** The member being given a nickname, and the group whose row it is in; or null. */
    private String nicknaming;
    private String nicknamingIn;
    /** How far each card's member list is scrolled, in pixels. */
    private final Map<String, Integer> memberScroll = new HashMap<>();

    /** What a right click or a double click does where, rebuilt each frame; latest drawn wins. */
    private record Hit(int left, int top, int right, int bottom, Runnable onRight, Runnable onDouble) {
        boolean contains(double x, double y) {
            return x >= left && x < right && y >= top && y < bottom;
        }
    }

    private final List<Hit> hits = new ArrayList<>();

    /** A card's member list, for the scroll wheel. */
    private record ListArea(String group, int left, int top, int right, int bottom, int max) {
    }

    private final List<ListArea> lists = new ArrayList<>();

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
        renaming = null;
        nicknaming = null;
    }

    @Override
    protected void drawTab(Body body, Tab tab) {
        hits.clear();
        lists.clear();
        switch (tab) {
            case TRUST -> trust.draw(body);
            case GROUPS -> {
                String error = Groups.takeError();
                if (error != null) {
                    say(RelayLang.text(error), SporeTheme.DANGER_TEXT);
                }
                Group open = settingsFor != null ? Groups.get(settingsFor) : null;
                if (open != null) {
                    drawSettings(body, open);
                } else {
                    settingsFor = null;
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
        drawStatus(body);
        drawInvites(body);

        if (everyServer) {
            Map<String, List<Group>> byServer = Groups.byServer();
            if (byServer.isEmpty()) {
                body.section(RelayLang.text("relay.groups.section"));
                body.label(RelayLang.text("relay.groups.none_anywhere"));
                return;
            }
            byServer.forEach((server, groups) -> {
                body.section(Component.literal(groups.get(0).serverHeading()),
                        groups.get(0).serverHeading().equals(server) ? null : Component.literal(server));
                drawCards(body, groups);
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
        List<Group> here = Groups.here();
        if (here.isEmpty()) {
            body.label(RelayLang.text("relay.groups.none_here"));
        }
        drawCards(body, here);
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

    private void drawInvites(Body body) {
        List<Groups.Invite> invites = Groups.invites();
        if (invites.isEmpty()) {
            return;
        }
        body.section(RelayLang.text("relay.groups.invites"));
        for (Groups.Invite invite : invites) {
            if (body.rowHovered()) {
                body.highlightRow();
            }
            int end = body.x() + body.font().width(invite.name());
            body.graphics().text(body.font(), Component.literal(invite.name()), body.x(), body.y(),
                    SporeTheme.TITLE_COLOR, false);
            String detail = RelayLang.text("relay.groups.invite.from", invite.from(),
                    invite.label() == null || invite.label().isBlank() ? invite.server() : invite.label())
                    .getString();
            int room = body.controlX(60 + 5 + 60) - 8 - (end + 6);
            body.graphics().text(body.font(), body.font().plainSubstrByWidth(detail, Math.max(room, 0)),
                    end + 6, body.y(), SporeTheme.MUTED_COLOR, false);
            int top = body.y() - 4;
            int x = body.controlX(60 + 5 + 60);
            TrustListPanel.drawButton(body, x, top, 60, RelayLang.text("relay.groups.invite.decline"), true,
                    () -> Groups.answer(invite, false));
            TrustListPanel.drawButton(body, x + 65, top, 60, RelayLang.text("relay.groups.invite.accept"),
                    false, () -> Groups.answer(invite, true));
            body.advance(SporeTheme.ROW_HEIGHT + 4);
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

    /** A card's full height, from its top edge to its bottom edge. */
    private static int cardHeight() {
        return CARD_HEADER + CARD_HEADINGS + VISIBLE_MEMBERS * MEMBER_ROW + 4 + CARD_FOOTER;
    }

    /**
     * The cards under a heading, in a dark box. The box's top is as far below the heading's text
     * as that text is below the top of the panel, so the two spacings match.
     */
    private void drawCards(Body body, List<Group> groups) {
        if (groups.isEmpty()) {
            return;
        }
        // section() leaves the row a line and 10px below the heading's top; the box goes a line
        // and CARD_PADDING below it, CARD_PADDING being where the body's first text sits.
        int boxTop = body.y() - 10 + SporeTheme.CARD_PADDING;
        int boxLeft = body.x();
        int boxRight = body.right() - SporeTheme.CARD_PADDING;
        int inner = groups.size() * cardHeight() + (groups.size() - 1) * CARD_GAP;
        int boxBottom = boxTop + 2 * CARDS_BOX_PAD + inner;
        SporeDraw.roundedPanel(body.graphics(), boxLeft, boxTop, boxRight, boxBottom, SporeTheme.PANEL_RADIUS,
                CARDS_BOX_FILL, SporeTheme.CARD_BORDER);
        // A card's top is drawn 4px above the row it is given.
        body.advance(boxTop + CARDS_BOX_PAD + 4 - body.y());
        for (Group g : groups) {
            drawCard(body, g, boxLeft + CARDS_BOX_PAD, boxRight - CARDS_BOX_PAD);
        }
        body.advance(boxBottom + 10 - body.y());
    }

    /** One group's card, at the body's current row, between {@code left} and {@code right}. */
    private void drawCard(Body body, Group g, int left, int right) {
        GuiGraphicsExtractor gfx = body.graphics();
        var font = body.font();
        UUID self = Groups.self();
        boolean owner = g.ownedBy(self);
        TeamConfig.GroupPrefs prefs = config.prefs(g.id);
        Set<UUID> online = Groups.online(g.id);
        int mx = body.mouseX();
        int my = body.mouseY();

        int top = body.y() - 4;
        int listTop = top + CARD_HEADER + CARD_HEADINGS;
        int listBottom = listTop + VISIBLE_MEMBERS * MEMBER_ROW + 4;
        int bottom = listBottom + CARD_FOOTER;
        SporeDraw.roundedPanel(gfx, left, top, right, bottom, SporeTheme.PANEL_RADIUS,
                CARD_FILL, SporeTheme.CARD_BORDER);

        // ---- header: the name, the settings cog, and who is on
        int nameLeft = left + 6;
        int nameRight = left + Math.max(120, (right - left) / 2);
        int nameTop = top + 4;
        if (g.id.equals(renaming)) {
            renameBox.place(gfx, nameLeft, nameTop, nameRight - nameLeft, body.viewTop(), body.viewBottom(),
                    renameBox.isFocused());
            body.addZone(new Zone(nameLeft, nameTop, nameRight, nameTop + SporeTheme.CONTROL_H,
                    () -> setFocused(renameBox.widget()), CursorTypes.IBEAM));
        } else {
            gfx.text(font, Component.literal(SporeDraw.trim(font, g.name, nameRight - nameLeft - 8)),
                    nameLeft + 2, nameTop + 6, SporeTheme.TITLE_COLOR, false);
            if (owner) {
                hits.add(new Hit(nameLeft, nameTop, nameRight, nameTop + SporeTheme.CONTROL_H,
                        null, () -> startRename(g)));
            }
        }

        int onlineCount = 0;
        for (Group.Member m : g.members) {
            if (online.contains(safe(m))) {
                onlineCount++;
            }
        }
        Component onlineText = RelayLang.text("relay.groups.online", onlineCount);
        int onlineWidth = font.width(onlineText) + 26;
        int onlineLeft = right - 6 - onlineWidth;
        SporeDraw.roundedPanel(gfx, onlineLeft, nameTop, right - 6, nameTop + SporeTheme.CONTROL_H,
                SporeTheme.CONTROL_RADIUS, SporeTheme.CONTROL_FILL, SporeTheme.CONTROL_BORDER);
        int dotY = nameTop + SporeTheme.CONTROL_H / 2 - 3;
        SporeDraw.roundedFill(gfx, onlineLeft + 7, dotY, onlineLeft + 13, dotY + 6, 2,
                onlineCount > 0 ? ONLINE_DOT : SporeTheme.MUTED_COLOR);
        gfx.text(font, onlineText, onlineLeft + 19, nameTop + 6, SporeTheme.LABEL_COLOR, false);

        // The settings cog: the icon alone, in the labels' colour. The texture is white, so the
        // tint is the colour it comes out.
        int cogLeft = onlineLeft - 3 - COG_SIZE;
        int cogTop = nameTop + (SporeTheme.CONTROL_H - COG_SIZE) / 2;
        gfx.blit(RenderPipelines.GUI_TEXTURED, COG, cogLeft, cogTop, 0, 0, COG_SIZE, COG_SIZE,
                COG_SIZE, COG_SIZE, SporeTheme.LABEL_COLOR);
        body.addZone(new Zone(cogLeft, cogTop, cogLeft + COG_SIZE, cogTop + COG_SIZE,
                TrustListPanel.clicking(() -> settingsFor = g.id), CursorTypes.POINTING_HAND));

        // ---- the members, scrolling inside their own box, under their columns' names
        int boxLeft = left + 6;
        int boxRight = right - 6;
        int sharingX = boxRight - 10 - SporeSwitch.WIDTH;
        int muteX = sharingX - 14 - SporeSwitch.WIDTH;
        int headingY = top + CARD_HEADER + 1;
        heading(body, RelayLang.text("relay.config.column.alerts"), muteX, headingY);
        heading(body, RelayLang.text("relay.config.column.visibility"), sharingX, headingY);
        SporeDraw.roundedPanel(gfx, boxLeft, listTop, boxRight, listBottom, SporeTheme.CONTROL_RADIUS,
                SporeTheme.CONTROL_FILL, SporeTheme.CONTROL_BORDER);
        List<Group.Member> members = ordered(g, online);
        int contentHeight = members.size() * MEMBER_ROW;
        int viewHeight = listBottom - listTop - 4;
        int max = Math.max(0, contentHeight - viewHeight);
        int scroll = Math.clamp(memberScroll.getOrDefault(g.id, 0), 0, max);
        memberScroll.put(g.id, scroll);
        lists.add(new ListArea(g.id, boxLeft, listTop, boxRight, listBottom, max));

        int clipTop = Math.max(listTop + 1, body.viewTop());
        int clipBottom = Math.min(listBottom - 1, body.viewBottom());
        if (clipBottom > clipTop) {
            gfx.enableScissor(boxLeft + 1, clipTop, boxRight - 1, clipBottom);
            for (int i = 0; i < members.size(); i++) {
                Group.Member m = members.get(i);
                int rowTop = listTop + 2 + i * MEMBER_ROW - scroll;
                if (rowTop + MEMBER_ROW <= clipTop || rowTop >= clipBottom) {
                    continue;
                }
                drawMember(body, g, prefs, m, online, rowTop, boxLeft, boxRight, muteX, sharingX,
                        clipTop, clipBottom, owner);
            }
            gfx.disableScissor();
        }
        // A pixel clear of the box's border, and kept off its rounded corners at either end.
        SporeDraw.scrollbar(gfx, boxRight - 5, listTop + 3, listBottom - listTop - 6, viewHeight,
                contentHeight, scroll);

        // ---- the foot: the group's mute, and leaving
        int footTop = listBottom + (CARD_FOOTER - SporeTheme.CONTROL_H) / 2;
        int leaveX = right - 6 - 70;
        TrustListPanel.drawButton(body, leaveX, footTop, 70, RelayLang.text("relay.groups.leave"), true,
                () -> askToLeave(g));
        int muteButtonX = leaveX - 5 - 60;
        TrustListPanel.drawButton(body, muteButtonX, footTop, 60,
                RelayLang.text(prefs.muted ? "relay.groups.unmute" : "relay.groups.mute"), false,
                () -> toggleGroupMute(g));
        Component note = owner ? RelayLang.text("relay.groups.you_own")
                : (!g.sharing ? RelayLang.text("relay.groups.pings_only") : null);
        if (prefs.muted) {
            note = RelayLang.text("relay.groups.muted_note");
        }
        if (note != null) {
            gfx.text(font, Component.literal(SporeDraw.trim(font, note.getString(), muteButtonX - left - 14)),
                    left + 8, footTop + 6, SporeTheme.MUTED_COLOR, false);
        }

        body.advance(bottom - top + CARD_GAP);
    }

    /** A column's name, centred over a switch drawn at {@code switchX}. */
    private static void heading(Body body, Component text, int switchX, int y) {
        int w = body.font().width(text);
        body.graphics().text(body.font(), text, switchX + (SporeSwitch.WIDTH - w) / 2, y,
                SporeTheme.MUTED_COLOR, false);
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

    private void drawMember(Body body, Group g, TeamConfig.GroupPrefs prefs, Group.Member m,
                            Set<UUID> online, int rowTop, int boxLeft, int boxRight, int muteX,
                            int sharingX, int clipTop, int clipBottom, boolean owner) {
        GuiGraphicsExtractor gfx = body.graphics();
        UUID id = safe(m);
        UUID self = Groups.self();
        boolean isSelf = id != null && id.equals(self);
        int mx = body.mouseX();
        int my = body.mouseY();
        int textY = rowTop + (MEMBER_ROW - 8) / 2;
        boolean inView = my >= clipTop && my < clipBottom;
        boolean hovered = inView && SporeDraw.inside(mx, my, boxLeft + 1, rowTop, boxRight - boxLeft - 2, MEMBER_ROW);
        if (hovered) {
            gfx.fill(boxLeft + 1, rowTop, boxRight - 1, rowTop + MEMBER_ROW, SporeTheme.ROW_HOVER);
        }
        boolean on = online.contains(id);
        int end;
        if (editingNick(g, m)) {
            TrustListPanel.drawFace(gfx, id, boxLeft + 6, textY);
            int boxX = boxLeft + 26;
            int boxTop = rowTop + (MEMBER_ROW - SporeTheme.CONTROL_H) / 2;
            int boxW = muteX - 10 - boxX;
            nickBox.place(gfx, boxX, boxTop, boxW, clipTop, clipBottom, nickBox.isFocused());
            body.addZone(new Zone(boxX, Math.max(boxTop, clipTop), boxX + boxW,
                    Math.min(boxTop + SporeTheme.CONTROL_H, clipBottom),
                    () -> setFocused(nickBox.widget()), CursorTypes.IBEAM));
            end = boxX + boxW;
        } else {
            end = drawName(body, id, m, boxLeft + 6, textY, on);
        }
        String tag = isSelf ? "relay.groups.you" : (m.id.equals(g.owner) ? "relay.groups.owner" : null);
        if (tag != null && !editingNick(g, m)) {
            gfx.text(body.font(), RelayLang.text(tag), end + 6, textY, SporeTheme.MUTED_COLOR, false);
        }
        int rowBottom = Math.min(rowTop + MEMBER_ROW, clipBottom);
        int rowTopClipped = Math.max(rowTop, clipTop);
        if (!isSelf && id != null) {
            hits.add(new Hit(boxLeft + 1, rowTopClipped, boxRight - 1, rowBottom,
                    () -> openMemberMenu(g, m, owner), null));
        }
        if (isSelf || id == null) {
            return;
        }

        // The trust list decides for anyone it has an entry for, so its switches stand in here,
        // greyed: changing them is done there.
        TeamConfig.TrustList list = config.activeList();
        TrustEntry entry = list != null ? TeamConfig.entryIn(list, id) : null;
        boolean muted = entry != null ? entry.mutePings : prefs.muted || prefs.mutedMembers.contains(m.id);
        boolean sharing = entry != null ? !entry.hidden : g.sharing && !prefs.hiddenMembers.contains(m.id);
        boolean muteEnabled = entry == null && !prefs.muted;
        boolean shareEnabled = entry == null && g.sharing;
        int switchY = rowTop + (MEMBER_ROW - SporeSwitch.HEIGHT) / 2;
        SporeSwitch.draw(gfx, muteX, switchY, muted, muteEnabled, inView ? mx : -1, my);
        SporeSwitch.draw(gfx, sharingX, switchY, sharing, shareEnabled, inView ? mx : -1, my);
        int zoneTop = Math.max(SporeSwitch.zoneTop(switchY), clipTop);
        int zoneBottom = Math.min(SporeSwitch.zoneTop(switchY) + SporeSwitch.zoneHeight(), clipBottom);
        if (zoneBottom > zoneTop) {
            if (muteEnabled) {
                body.addZone(new Zone(muteX, zoneTop, muteX + SporeSwitch.WIDTH, zoneBottom, () -> {
                    flip(prefs.mutedMembers, m.id);
                    saveAndSync();
                }, CursorTypes.POINTING_HAND));
            }
            if (shareEnabled) {
                body.addZone(new Zone(sharingX, zoneTop, sharingX + SporeSwitch.WIDTH, zoneBottom, () -> {
                    flip(prefs.hiddenMembers, m.id);
                    saveAndSync();
                }, CursorTypes.POINTING_HAND));
            }
        }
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
        if (tab != Tab.GROUPS) {
            return false;
        }
        for (ListArea area : lists) {
            if (mouseX >= area.left() && mouseX < area.right() && mouseY >= area.top()
                    && mouseY < area.bottom() && area.max() > 0) {
                int now = memberScroll.getOrDefault(area.group(), 0);
                memberScroll.put(area.group(), Math.clamp(now - (int) (deltaY * MEMBER_ROW), 0, area.max()));
                return true;
            }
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
        return false;
    }

    // -------------------------------------------------------- settings page

    private void drawSettings(Body body, Group g) {
        boolean owner = g.ownedBy(Groups.self());
        int top = body.y() - 4;
        TrustListPanel.drawButton(body, body.x(), top, 60, RelayLang.text("relay.groups.back"), false,
                () -> settingsFor = null);
        body.graphics().text(body.font(), Component.literal(g.name), body.x() + 70, body.y(),
                SporeTheme.TITLE_COLOR, false);
        body.graphics().text(body.font(), Component.literal(g.serverHeading()),
                body.right() - SporeTheme.CARD_PADDING - body.font().width(g.serverHeading()), body.y(),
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

        body.section(RelayLang.text("relay.groups.members", g.members.size()),
                RelayLang.text("relay.groups.members.hint"));
        Set<UUID> online = Groups.online(g.id);
        for (Group.Member m : ordered(g, online)) {
            UUID id = safe(m);
            if (body.rowHovered()) {
                body.highlightRow();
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
                hits.add(new Hit(body.x(), body.y() - 5, body.right() - SporeTheme.CARD_PADDING,
                        body.y() + SporeTheme.ROW_HEIGHT - 5, () -> openMemberMenu(g, m, owner), null));
            }
            body.advance(SporeTheme.ROW_HEIGHT);
        }
        body.advance(6);
        int leaveTop = body.y() - 4;
        TrustListPanel.drawButton(body, body.controlX(90), leaveTop, 90, RelayLang.text("relay.groups.leave"),
                true, () -> askToLeave(g));
        body.advance(SporeTheme.ROW_HEIGHT);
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
