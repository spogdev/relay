package dev.spog.teamlocator.client.gui;

import net.minecraft.client.gui.cursor.StandardCursors;
import dev.spog.spore.ui.screen.SporeConfigScreen;
import dev.spog.spore.ui.screen.Zone;
import dev.spog.spore.ui.theme.SporeDraw;
import dev.spog.spore.ui.theme.SporeTheme;
import dev.spog.spore.ui.widget.SporeDropdown;
import dev.spog.spore.ui.widget.SporeTextBox;
import dev.spog.teamlocator.client.RelayLang;
import dev.spog.teamlocator.client.Skins;
import dev.spog.teamlocator.client.TeamLocatorClient;
import dev.spog.teamlocator.client.config.TeamConfig;
import dev.spog.teamlocator.client.config.TrustEntry;
import dev.spog.teamlocator.client.net.NameLookup;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.util.DefaultSkinHelper;
import net.minecraft.text.Text;
import net.minecraft.entity.player.SkinTextures;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The trust list: which list is in use, a box to add a player, and a row per player with Mute and
 * Sharing switches and a remove X. Under them, everyone a group on this server brings in who has
 * no entry of their own, marked with the group they came from.
 *
 * <p>A trust-list entry decides for its player over any group. So flipping a switch on an inherited
 * row gives that player an entry, starting from what their groups had them at, and from then on the
 * list decides; removing the entry hands them back to their groups.
 *
 * <p>Shared by the config screen's Trust tab and the Relay menu's, so the two cannot drift apart.
 */
@Environment(EnvType.CLIENT)
public final class TrustListPanel {
    /**
     * Where the remove X sits: its centre column, this far left of the Mute column, so its click
     * area ends just short of that column's. Measured from the columns rather than the body's
     * right edge, which the Sharing column now reaches and would draw over it.
     */
    private static final int REMOVE_INSET = 10;
    /** Rows above and below the X's centre row; the glyph is 2 * ARM + 2 wide, 2 * ARM + 1 tall. */
    private static final int REMOVE_ARM = 5;
    /** Half the click area, a little larger than the glyph so it is not fiddly to hit. */
    private static final int REMOVE_HALF = 8;
    /** Faint until hovered, so a column of them does not read as a column of warnings. */
    private static final int REMOVE_COLOR = 0x60FF5555;
    private static final int REMOVE_COLOR_HOVER = 0xFFFF5555;

    private final TeamConfig config;
    private final SporeDropdown<TeamConfig.Mode> activeMode;
    private final SporeTextBox nameInput;
    /** Gives a text box the screen's focus. */
    private final Consumer<TextFieldWidget> focus;

    /** Set by a row's remove X and consumed on the next draw; see {@link #drawRemoveX}. */
    private TrustEntry pendingRemoval;

    /** The result of the last name lookup, shown beside the Add button. */
    private Text addStatus;
    private int addStatusColor;

    public TrustListPanel(TeamConfig config, Consumer<TextFieldWidget> focus) {
        this.config = config;
        this.focus = focus;
        // Remembered for this server, so the next join restores it, and pushed to the relay now:
        // switching lists changes who we share with, and without the push the relay kept the old
        // list's sharing set until something else -- a Sharing switch -- happened to sync.
        activeMode = new SporeDropdown<>(value -> {
            config.chooseActiveMode(value);
            TeamLocatorClient.syncToServer();
        });
        nameInput = new SporeTextBox(MinecraftClient.getInstance().textRenderer, 130,
                RelayLang.text("relay.config.add_player"), value -> {
                });
        nameInput.setMaxLength(16);
        nameInput.setHint(RelayLang.text("relay.config.add_player"));
    }

    /** The name box, for the screen to register. */
    public SporeTextBox nameInput() {
        return nameInput;
    }

    public void draw(SporeConfigScreen<?>.Body body) {
        // With no server there is no server list to edit: pin the mode to
        // GLOBAL and grey the control out rather than letting it select an
        // unusable state.
        boolean serverAvailable = TeamConfig.currentServerKey() != null;
        if (!serverAvailable && config.activeMode == TeamConfig.Mode.SERVER) {
            config.activeMode = TeamConfig.Mode.GLOBAL;
            config.save();
        }

        body.section(RelayLang.text("relay.config.section.trust"));

        activeMode.setEntries(List.of(
                new SporeDropdown.Entry<>(TeamConfig.Mode.GLOBAL,
                        modeLabel(TeamConfig.Mode.GLOBAL).getString()),
                new SporeDropdown.Entry<>(TeamConfig.Mode.SERVER,
                        modeLabel(TeamConfig.Mode.SERVER).getString())));
        activeMode.setEnabled(serverAvailable,
                serverAvailable ? null : RelayLang.text("relay.config.no_server"));
        // Drawn here, not by the dropdown, which mutes its label while disabled: outside a server only
        // the control is unavailable, and the label should still match the Add Player row below it.
        // After the dropdown, so the row's hover highlight it paints sits under the label too.
        int activeListY = body.controlLabelY();
        body.dropdown(Text.empty(), activeMode, config.activeMode, null);
        body.graphics().drawText(body.font(), RelayLang.text("relay.config.active_list"),
                body.x(), activeListY, SporeTheme.LABEL_COLOR, true);

        drawAddPlayerRow(body);

        // The X's zone fires from mouseClicked, a separate pass from this one, so it records its
        // target and the removal happens here on the next draw -- also keeping it out of the
        // iteration below, which a live remove would break.
        List<TrustEntry> entries = currentList();
        if (pendingRemoval != null) {
            entries.remove(pendingRemoval);
            pendingRemoval = null;
            config.save();
            TeamLocatorClient.syncToServer();
        }
        Map<UUID, TeamConfig.Inherited> inherited = config.inheritedHere();
        if (entries.isEmpty() && inherited.isEmpty()) {
            body.label(RelayLang.text("relay.config.trust_empty"));
            return;
        }

        body.columnHeading(RelayLang.text("relay.config.column.alerts"), 0, 2);
        body.columnHeading(RelayLang.text("relay.config.column.visibility"), 1, 2);
        body.endHeadings();

        for (TrustEntry entry : entries) {
            if (body.rowHovered()) {
                body.highlightRow();
            }

            // Left of the switch columns, clear of their click areas.
            drawRemoveX(body, entry);

            // Each switch reads as its own column heading, so on means what the heading says.
            // "Mute" on means silenced, and muting is the opt-in, so a new entry sits off.
            body.columnSwitch(0, 2, entry.mutePings, true, on -> {
                entry.mutePings = on;
                config.save();
                TeamLocatorClient.syncToServer();
            });
            // "Sharing" on means this player gets our coordinates. That is the default, which is
            // why the stored field is the negative one: hidden drops them from the sharing set.
            body.columnSwitch(1, 2, !entry.hidden, true, on -> {
                entry.hidden = !on;
                config.save();
                TeamLocatorClient.syncToServer();
            });

            drawFaceAndName(body, safeUuid(entry), entry.name, null);
            body.advance(SporeTheme.ROW_HEIGHT);
        }

        inherited.forEach((id, how) -> {
            if (body.rowHovered()) {
                body.highlightRow();
            }
            // Either switch turns them into an entry of their own, starting from where their
            // groups had them, with that one switch changed.
            body.columnSwitch(0, 2, how.muted(), true, on -> adopt(id, how, on, !how.sharing()));
            body.columnSwitch(1, 2, how.sharing(), true, on -> adopt(id, how, how.muted(), !on));
            drawFaceAndName(body, id, how.name(), how.group().name);
            body.tooltipFor(body.x(), body.y() - 4, body.columnX(0, 2) - 4, body.y() + 12,
                    RelayLang.text("relay.config.trust_inherited.tooltip", how.group().name));
            body.advance(SporeTheme.ROW_HEIGHT);
        });
    }

    /** Gives a group member an entry of their own in the selected list. */
    private void adopt(UUID id, TeamConfig.Inherited how, boolean muted, boolean hidden) {
        TrustEntry entry = new TrustEntry(id, how.name());
        entry.mutePings = muted;
        entry.hidden = hidden;
        currentList().add(entry);
        config.save();
        TeamLocatorClient.syncToServer();
    }

    /**
     * The remove X at the right end of a trust row. Drawn by hand rather than with
     * {@link dev.spog.spore.ui.widget.SporeIconButton}: that is a real widget, so it would not
     * scroll with the row, and it paints a panel border this row does not want.
     *
     * <p>Clicking only records the entry in {@link #pendingRemoval}; the list is edited on the
     * next draw, since zones fire from {@code mouseClicked} rather than from this pass.
     */
    private void drawRemoveX(SporeConfigScreen<?>.Body body, TrustEntry entry) {
        int cx = body.columnX(0, 2) - REMOVE_INSET;
        // The glyph's centre is half a pixel above cy, which puts it on the switches' centre
        // line: columnSwitch draws them at y - 2, twelve tall.
        int cy = body.y() + 4;
        // The glyph spans cx - ARM to cx + ARM + 2, so its middle is cx + 1.
        int left = cx + 1 - REMOVE_HALF;
        int top = cy - REMOVE_HALF;
        int size = REMOVE_HALF * 2;
        boolean hovered = SporeDraw.inside(body.mouseX(), body.mouseY(), left, top, size, size);
        drawX(body.graphics(), cx, cy, hovered ? REMOVE_COLOR_HOVER : REMOVE_COLOR);
        body.addZone(new Zone(left, top, left + size, top + size,
                () -> pendingRemoval = entry, StandardCursors.POINTING_HAND));
    }

    /** An X centred half a pixel above {@code cy}, its middle column at {@code cx + 1}. */
    static void drawX(net.minecraft.client.gui.DrawContext graphics, int cx, int cy, int color) {
        for (int r = -REMOVE_ARM; r <= REMOVE_ARM; r++) {
            // Each diagonal is two pixels wide on every row. Where the two meet in the middle
            // they cover the same pixels, and filling those twice with a translucent colour
            // draws them darker than the arms -- so overlapping runs are filled once.
            int a = cx + r;
            int b = cx - r;
            int lo = Math.min(a, b);
            int hi = Math.max(a, b);
            if (hi < lo + 2) {
                graphics.fill(lo, cy + r, hi + 2, cy + r + 1, color);
            } else {
                graphics.fill(lo, cy + r, lo + 2, cy + r + 1, color);
                graphics.fill(hi, cy + r, hi + 2, cy + r + 1, color);
            }
        }
    }

    /** The name field and the Add button beside it. */
    private void drawAddPlayerRow(SporeConfigScreen<?>.Body body) {
        body.hoverControlRow();
        body.graphics().drawText(body.font(), RelayLang.text("relay.config.add_player"),
                body.x(), body.controlLabelY(), SporeTheme.LABEL_COLOR, true);

        // The box and the Add button end together at the panel's padding.
        int boxX = body.controlX(130 + 5 + 65);
        int top = body.y() - 4;
        nameInput.place(body.graphics(), boxX, top, 130, body.viewTop(), body.viewBottom(),
                nameInput.isFocused());
        body.addZone(new Zone(boxX, top, boxX + 130, top + SporeTheme.CONTROL_H,
                () -> focus.accept(nameInput.widget()), StandardCursors.IBEAM));

        // The Add button, drawn rather than a widget so it scrolls with the
        // row it belongs to.
        int buttonX = boxX + 135;
        drawButton(body, buttonX, top, 65, RelayLang.text("relay.config.add"), false,
                this::addTypedPlayer);

        // Between the label and the box, ending just short of the box: beside the button it ran off
        // the right of the screen. Cut short rather than run into the label.
        if (addStatus != null) {
            int from = body.x() + body.font().getWidth(RelayLang.text("relay.config.add_player")) + 8;
            int room = boxX - 6 - from;
            String status = body.font().trimToWidth(addStatus.getString(), Math.max(room, 0));
            body.graphics().drawText(body.font(), status, boxX - 6 - body.font().getWidth(status),
                    body.controlLabelY(), addStatusColor, false);
        }
        body.advance(SporeTheme.ROW_HEIGHT + 8);
    }

    /** A button drawn in a row, so it scrolls with it; danger colours it as one. */
    /** What a button does, by its colour: nothing much, lose something, or make something. */
    enum Tone {
        PLAIN, DANGER, GO
    }

    static void drawButton(SporeConfigScreen<?>.Body body, int x, int top, int width, Text label,
                           boolean danger, Runnable onPress) {
        drawButton(body, x, top, width, label, danger ? Tone.DANGER : Tone.PLAIN, onPress);
    }

    static void drawButton(SporeConfigScreen<?>.Body body, int x, int top, int width, Text label,
                           Tone tone, Runnable onPress) {
        boolean hovered = SporeDraw.inside(body.mouseX(), body.mouseY(), x, top, width, SporeTheme.CONTROL_H);
        // Tinted in their colour at rest, strongly filled and lit at the edge under the pointer.
        int fill = switch (tone) {
            case DANGER -> hovered ? SporeTheme.DANGER_FILL_HOVER : SporeTheme.DANGER_FILL;
            case GO -> hovered ? SporeTheme.GO_FILL_HOVER : SporeTheme.GO_FILL;
            case PLAIN -> hovered ? SporeTheme.BUTTON_FILL_HOVER : SporeTheme.BUTTON_FILL;
        };
        int border = switch (tone) {
            case DANGER -> hovered ? SporeTheme.DANGER_TEXT : SporeTheme.DANGER_BORDER;
            case GO -> hovered ? SporeTheme.GO_TEXT : SporeTheme.GO_BORDER;
            case PLAIN -> hovered ? SporeTheme.CONTROL_BORDER_ACTIVE : SporeTheme.CONTROL_BORDER;
        };
        int text = switch (tone) {
            case DANGER -> SporeTheme.DANGER_TEXT;
            case GO -> SporeTheme.GO_TEXT;
            case PLAIN -> SporeTheme.BUTTON_TEXT;
        };
        SporeDraw.panel(body.graphics(), x, top, x + width, top + SporeTheme.CONTROL_H, fill, border);
        SporeDraw.centered(body.graphics(), body.font(), label, x, top, width, SporeTheme.CONTROL_H, text);
        body.addZone(new Zone(x, top, x + width, top + SporeTheme.CONTROL_H, clicking(onPress),
                StandardCursors.POINTING_HAND));
    }

    /** {@code action} with the click a vanilla button makes, which a drawn button has to play itself. */
    static Runnable clicking(Runnable action) {
        return () -> {
            MinecraftClient.getInstance().getSoundManager().play(
                    net.minecraft.client.sound.PositionedSoundInstance.ui(
                            net.minecraft.sound.SoundEvents.UI_BUTTON_CLICK, 1.0f));
            action.run();
        };
    }

    /**
     * A player's face and name at the current row, and the group they came from after it when
     * {@code via} is set.
     */
    static void drawFaceAndName(SporeConfigScreen<?>.Body body, UUID id, String stored, String via) {
        int end = drawFaceAndName(body.graphics(), body.font(), id, stored, body.x(), body.y(),
                SporeTheme.TITLE_COLOR);
        if (via != null) {
            body.graphics().drawText(body.font(), RelayLang.text("relay.config.trust_inherited", via),
                    end + 6, body.y(), SporeTheme.MUTED_COLOR, false);
        }
    }

    /**
     * A face and name with its text at {@code y}; returns where the name ends. A name is preferred
     * from the tab list, which is current, over the stored one, which was right when it was saved.
     */
    static int drawFaceAndName(net.minecraft.client.gui.DrawContext graphics,
                               net.minecraft.client.font.TextRenderer font, UUID id, String stored, int x, int y,
                               int color) {
        String name = stored != null ? stored : (id != null ? id.toString().substring(0, 8) : "?");
        MinecraftClient mc = MinecraftClient.getInstance();
        if (id != null && mc.getNetworkHandler() != null) {
            PlayerListEntry info = mc.getNetworkHandler().getPlayerListEntry(id);
            if (info != null) {
                name = info.getProfile().name();
            }
        }
        return drawFaceAndLabel(graphics, font, id, name, x, y, color);
    }

    /** A player's face with {@code label} beside it as given -- a nickname, say. Returns its end. */
    static int drawFaceAndLabel(net.minecraft.client.gui.DrawContext graphics,
                                net.minecraft.client.font.TextRenderer font, UUID id, String label, int x, int y,
                                int color) {
        drawFace(graphics, id, x, y);
        graphics.drawText(font, Text.literal(label), x + 20, y, color, false);
        return x + 20 + font.getWidth(label);
    }

    /** A player's face, centred on the switches' centre line, y + 3.5. */
    static void drawFace(net.minecraft.client.gui.DrawContext graphics, UUID id, int x, int y) {
        MinecraftClient mc = MinecraftClient.getInstance();
        SkinTextures skin;
        if (id != null) {
            // Fetched from Mojang when the tab list has no entry, so a face shows from the
            // multiplayer screen and for players on other servers too.
            skin = Skins.of(mc, id);
        } else {
            skin = DefaultSkinHelper.getSteve();
        }
        PlayerSkinDrawer.draw(graphics, skin, x, y - 3, 14);
    }

    private List<TrustEntry> currentList() {
        TeamConfig.TrustList list = config.activeList();
        // A mutable list even when disconnected in SERVER mode, so add and
        // remove callbacks that slip past their guards cannot throw
        // UnsupportedOperationException.
        return list != null ? list.trusted : new java.util.ArrayList<>();
    }

    /** The entry's id, or null when the stored value is not a valid uuid. */
    private static UUID safeUuid(TrustEntry entry) {
        try {
            return entry.uuid();
        } catch (Exception e) {
            return null;
        }
    }

    private void addEntry(UUID id, String name) {
        List<TrustEntry> list = currentList();
        for (TrustEntry existing : list) {
            if (id.equals(safeUuid(existing))) {
                return;
            }
        }
        list.add(new TrustEntry(id, name));
        config.save();
        // Pushed to the relay now, as every other change to the list is. Without it the relay kept
        // the old sharing set, so the new player saw nothing until some later change -- in
        // practice flipping a Sharing switch -- happened to sync.
        TeamLocatorClient.syncToServer();
    }

    private void addTypedPlayer() {
        String typed = nameInput.value().trim();
        if (typed.isEmpty()) {
            return;
        }
        PlayerListEntry listed = MinecraftClient.getInstance().getNetworkHandler() != null
                ? MinecraftClient.getInstance().getNetworkHandler().getPlayerListEntry(typed)
                : null;
        if (listed != null) {
            addEntry(listed.getProfile().id(), listed.getProfile().name());
            nameInput.setValue("");
            addStatus = null;
            return;
        }
        addStatus = RelayLang.text("relay.config.lookup_pending", typed);
        addStatusColor = SporeTheme.MUTED_COLOR;
        NameLookup.resolve(typed).whenComplete((resolved, err) ->
                MinecraftClient.getInstance().execute(() -> {
                    if (resolved == null) {
                        addStatus = RelayLang.text("relay.config.lookup_failed", typed);
                        addStatusColor = SporeTheme.DANGER_TEXT;
                        return;
                    }
                    addEntry(resolved.id(), resolved.name());
                    nameInput.setValue("");
                    addStatus = null;
                }));
    }

    private static Text modeLabel(TeamConfig.Mode mode) {
        return RelayLang.text(mode == TeamConfig.Mode.GLOBAL
                ? "relay.config.active_list.global" : "relay.config.active_list.server");
    }
}
