package dev.spog.teamlocator.client.gui;

import dev.spog.spore.ui.screen.SporeConfigScreen;
import dev.spog.spore.ui.screen.SporeTab;
import dev.spog.spore.ui.screen.Tooltips;
import dev.spog.spore.ui.theme.SporeDraw;
import dev.spog.spore.ui.theme.SporeTheme;
import dev.spog.spore.ui.widget.SporeButton;
import dev.spog.spore.ui.widget.SporeDropdown;
import dev.spog.spore.ui.widget.SporeSlider;
import dev.spog.spore.ui.widget.SporeTextBox;
import dev.spog.teamlocator.client.PingPalette;
import dev.spog.teamlocator.client.RelayLang;
import dev.spog.teamlocator.client.RelaySettings;
import dev.spog.teamlocator.client.RelayToasts;
import dev.spog.teamlocator.client.Skins;
import dev.spog.teamlocator.client.TeamLocatorClient;
import dev.spog.teamlocator.client.compat.xaero.XaeroCompat;
import dev.spog.teamlocator.client.config.TeamConfig;
import dev.spog.teamlocator.client.groups.Groups;
import dev.spog.teamlocator.client.trust.TrustListPanel;
import dev.spog.teamlocator.client.net.NameLookup;
import dev.spog.teamlocator.client.net.RelayClient;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Relay's settings.
 *
 * <p>The frame, tabs, scrolling, tooltips, cursors and Done button come from
 * {@link SporeConfigScreen}; what is left here is the settings themselves.
 * This file was about fifteen hundred lines before, most of it the panel
 * chrome and a set of row helpers that SpogTiers had its own near-identical
 * copy of -- the two had drifted apart in spacing and in three shades of grey,
 * which is what the shared library exists to stop.
 *
 * <p>Three controls are still drawn by hand, because they are this mod's own
 * rather than anything a settings library should know about: the HUD's X/Y
 * position as two half-width sliders on one row, the HUD scale as a
 * multiplier, and the two hex colour fields with a live swatch. They use the
 * library's own primitives, so they scroll, clip, highlight and drag like
 * every other row.
 */
@Environment(EnvType.CLIENT)
public class TeamLocatorConfigScreen extends SporeConfigScreen<TeamLocatorConfigScreen.Tab> {
    private static final int LINK_GAP = 4;
    private List<LinkButton> links = List.of();
    private int[] maxDistanceBar;
    private SporeButton done;
    private int[][] generalButtons;
    private static final int STATUS_GREEN = 0xFF55DD66;
    private static final int STATUS_ORANGE = 0xFFFFA630;
    private static final int STATUS_RED = 0xFFFF5555;

    /** Which page is showing. */
    public enum Tab implements SporeTab {
        LOCATIONS("relay.config.tab.locations"),
        CHAT("relay.config.tab.chat"),
        GROUPS("relay.config.tab.groups"),
        HUD("relay.config.tab.hud"),
        PINGS("relay.config.tab.pings"),
        TOASTS("relay.config.tab.toasts"),
        GENERAL("relay.config.tab.general"),
        INTEGRATIONS("relay.config.tab.integrations"),
        TRUST("relay.config.tab.trust");

        private final String key;

        Tab(String key) {
            this.key = key;
        }

        @Override
        public String title() {
            return RelayLang.text(key).getString();
        }
    }


    private final Screen parent;
    private final TeamConfig config;

    private final SporeDropdown<TeamConfig.HudAlign> hudAlign;
    private final SporeDropdown<TeamConfig.ArmorDisplay> armorDisplay;
    private final SporeDropdown<TeamConfig.DurabilityDisplay> durabilityDisplay;
    private final SporeDropdown<Integer> pingColor;
    private final SporeDropdown<TeamConfig.PathFindingMode> pathFinding;
    private final SporeDropdown<TeamConfig.PathPearls> pathPearls;
    private final SporeDropdown<TeamConfig.DefaultGroupChat> defaultGroupChat;
    private final SporeDropdown<TeamConfig.InvitesFrom> invitesFrom;
    private final SporeDropdown<TeamConfig.ChatForwarding> chatForwarding;
    private final SporeDropdown<TeamConfig.PermissionSync> permissionSync;
    private final SporeDropdown<TeamConfig.ButtonCorner> buttonCorner;

    private final TrustListPanel trust;
    /** The banners of the tab being drawn. */
    private ConfigBanners banners;
    private int[] bannerLink;
    private final SporeTextBox chatPrefixInput;
    private final SporeTextBox primaryColorInput;
    private final SporeTextBox secondaryColorInput;
    private final SporeTextBox pingCustomInput;
    private final ColorPicker picker;
    private int[] unlockRow;
    /** The swatch beside Ping Color, as left and top, while it opens the picker. */
    private int[] pingSwatch;

    public TeamLocatorConfigScreen(Screen parent, TeamConfig config) {
        super(parent, Component.literal("Relay"), tabs(config), Tab.LOCATIONS);
        this.parent = parent;
        this.config = config;

        var font = Minecraft.getInstance().font;

        hudAlign = new SporeDropdown<>(value -> {
            config.hudAlign = value;
            config.save();
        });
        armorDisplay = new SporeDropdown<>(value -> {
            config.hudArmorDisplay = value;
            config.save();
        });
        durabilityDisplay = new SporeDropdown<>(value -> {
            config.hudDurabilityDisplay = value;
            config.save();
        });
        pingColor = new SporeDropdown<>(value -> {
            config.pingColorIndex = value;
            config.save();
        });
        pathFinding = new SporeDropdown<>(value -> {
            config.pathFindingMode = value;
            config.save();
        });
        pathPearls = new SporeDropdown<>(value -> {
            config.pathPearls = value;
            config.save();
        });
        defaultGroupChat = new SporeDropdown<>(value -> {
            config.defaultGroupChat = value;
            config.save();
        });
        permissionSync = new SporeDropdown<>(value -> {
            config.permissionSync = value;
            config.save();
            // Who is shared with and muted may have changed with it.
            TeamLocatorClient.syncToServer();
        });
        buttonCorner = new SporeDropdown<>(value -> {
            config.groupsButtonPosition = value;
            config.save();
        });
        chatForwarding = new SporeDropdown<>(value -> {
            config.chatForwarding = value;
            config.save();
        });
        invitesFrom = new SporeDropdown<>(value -> {
            config.invitesFrom = value;
            config.save();
            Groups.declineUnwanted();
        });

        chatPrefixInput = new SporeTextBox(font, 60, RelayLang.text("relay.config.chat_prefix"),
                value -> {
                    config.chatPrefix = value;
                    config.save();
                });
        chatPrefixInput.setMaxLength(1);
        chatPrefixInput.setValue(config.chatPrefix);

        trust = new TrustListPanel(config, this::setFocused);

        pingCustomInput = colorBox(font, config.pingCustomColor,
                "relay.config.ping_custom_color", this::typedPingColor);
        picker = new ColorPicker(pingCustomInput, value -> {
            config.pingCustomColor = value;
            config.save();
        });
        primaryColorInput = colorBox(font, config.hudPrimaryColor,
                "relay.config.hud_primary_color", value -> {
                    config.hudPrimaryColor = value;
                    config.save();
                });
        secondaryColorInput = colorBox(font, config.hudSecondaryColor,
                "relay.config.hud_secondary_color", value -> {
                    config.hudSecondaryColor = value;
                    config.save();
                });
    }

    /** Every tab, bar Trust List while the relay has trust lists off. */
    private static Tab[] tabs(TeamConfig config) {
        return java.util.Arrays.stream(Tab.values())
                .filter(tab -> tab != Tab.TRUST || config.trustListEnabled())
                .toArray(Tab[]::new);
    }

    /** Puts a fresh copy of this screen up, on the same tab if it still has it. */
    public void reopen() {
        TeamLocatorConfigScreen fresh = new TeamLocatorConfigScreen(parent, config);
        if (activeTab() != Tab.TRUST || config.trustListEnabled()) {
            fresh.setActiveTab(activeTab());
        }
        Minecraft.getInstance().setScreenAndShow(fresh);
    }

    private SporeTextBox colorBox(net.minecraft.client.gui.Font font, String initial,
            String key, java.util.function.Consumer<String> onChange) {
        SporeTextBox box = new SporeTextBox(font, 70, RelayLang.text(key), onChange);
        box.setMaxLength(7);
        box.setValue(initial);
        return box;
    }

    @Override
    protected void init() {
        super.init();
        // A resize moves everything the picker was opened beside.
        picker.close();
        register(chatPrefixInput);
        register(trust.nameInput());
        register(primaryColorInput);
        register(secondaryColorInput);
        register(pingCustomInput);
        // Beside Done, which is the first of the library's buttons.
        done = children().stream().filter(SporeButton.class::isInstance).map(SporeButton.class::cast)
                .findFirst().orElseThrow();
        int step = LINK_GAP + LinkButton.SIZE;
        int left = done.getX() - 3 * step;
        links = List.of(
                new LinkButton(left, done.getY(), "discord", "https://discord.com/invite/3sdSqVqPwq"),
                new LinkButton(left + step, done.getY(), "modrinth", "https://modrinth.com/mod/relay"),
                new LinkButton(left + 2 * step, done.getY(), "kofi", "https://ko-fi.com/spogdev"));
        links.forEach(this::addRenderableWidget);
    }

    @Override
    protected boolean slidesBetweenTabs() {
        return true;
    }

    /** The relay's status across from Done, and whatever the pointer is on beside it named above. */
    @Override
    protected void drawTabOverlay(GuiGraphicsExtractor graphics, Tab tab, int mouseX, int mouseY) {
        drawStatus(graphics);
        for (LinkButton link : links) {
            if (link.isHovered()) {
                Tooltips.drawPointing(graphics, font, link.getMessage().getString(),
                        link.getX() + LinkButton.SIZE / 2, link.getY(), width);
            }
        }
    }

    /** A coloured dot, or a cross for a ban, and what it means, in the footer's left corner. */
    private void drawStatus(GuiGraphicsExtractor graphics) {
        RelayClient.Status status = TeamLocatorClient.RELAY.status();
        int colour = switch (status) {
            case CONNECTED -> STATUS_GREEN;
            case RECONNECTING -> STATUS_ORANGE;
            case DISCONNECTED, BANNED -> STATUS_RED;
        };
        String text = RelayLang.text("relay.config.status." + status.name().toLowerCase(Locale.ROOT)).getString();
        if (status == RelayClient.Status.RECONNECTING) {
            // One dot, two, three, none again: it is still at it.
            text += ".".repeat((int) (System.currentTimeMillis() / 400 % 4));
        }
        // The panel is centred, so its left edge mirrors its right, which Done stands inside.
        int x = width - (done.getX() + done.getWidth() + DONE_INSET) + DONE_INSET + 4;
        int y = done.getY() + (DONE_HEIGHT - 6) / 2;
        if (status == RelayClient.Status.BANNED) {
            // A heavy cross, two pixels a stroke.
            for (int i = 0; i < 7; i++) {
                graphics.fill(x - 1 + i, y + i, x + 1 + i, y + i + 1, colour);
                graphics.fill(x + 5 - i, y + i, x + 7 - i, y + i + 1, colour);
            }
        } else {
            graphics.fill(x + 1, y, x + 5, y + 6, colour);
            graphics.fill(x, y + 1, x + 6, y + 5, colour);
        }
        graphics.text(font, text, x + 11, y - 1, SporeTheme.TEXT_COLOR, false);
    }

    /** Where the link buttons are, as left and top, for the client gametest. */
    public List<int[]> linksForTest() {
        return links.stream().map(link -> new int[] {link.getX(), link.getY()}).toList();
    }

    /**
     * Switches tabs from outside the screen, for the client gametest.
     *
     * <p>{@code setActiveTab} is protected, as it should be -- a tab is
     * changed by clicking one -- so this exposes it rather than weakening the
     * library's base class for a test's sake.
     *
     * @param tab the tab to show
     */
    public void openTabForTest(Tab tab) {
        setActiveTab(tab);
    }

    /**
     * Reset to Default, once confirmed: every setting goes back to its default and the trust lists
     * stay. The screen is rebuilt on the same tab, since its text boxes hold the old values.
     */
    private void askToReset() {
        confirm(RelayLang.text(config.trustListEnabled()
                        ? "relay.config.reset.confirm" : "relay.config.reset.confirm_no_trust"),
                RelayLang.text("relay.config.reset.confirm_button"), this::resetToDefault);
    }

    /** Where a banner's link to the Groups menu was last drawn; for the client gametest. */
    public int[] bannerLinkForTest() {
        return bannerLink;
    }

    /** Presses Reset to Default, for the tests, which screenshot the question it asks. */
    public void askToResetForTest() {
        askToReset();
    }

    /** What Reset to Default does once confirmed; public for the tests, which skip the question. */
    public void resetToDefault() {
        config.resetSettings();
        config.save();
        TeamLocatorClient.syncToServer();
        reopen();
    }

    @Override
    protected void drawTab(Body body, Tab tab) {
        RelaySettings relay = config.relaySettings;
        banners = new ConfigBanners(body, tab.name(), relay != null ? relay.banners
                : List.of(TrustListPanel.builtInBanner()), bounds -> bannerLink = bounds);
        banners.at("top");
        switch (tab) {
            case GENERAL -> drawGeneral(body);
            case LOCATIONS -> drawLocations(body);
            case CHAT -> drawChat(body);
            case GROUPS -> drawGroups(body);
            case HUD -> drawHud(body);
            case PINGS -> drawPings(body);
            case TOASTS -> drawToasts(body);
            case INTEGRATIONS -> drawIntegrations(body);
            case TRUST -> trust.draw(body, banners::at);
        }
        banners.rest();
    }

    // ------------------------------------------------------ Colour picker

    private void typedPingColor(String value) {
        config.pingCustomColor = value;
        config.save();
        picker.typed(value);
    }

    /** While the picker is open the pointer is its own: nothing beneath it lights up. */
    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        boolean picking = picker.isOpen();
        super.extractRenderState(graphics, picking ? -1000 : mouseX, picking ? -1000 : mouseY, partialTick);
        if (!picker.isOpen()) {
            return;
        }
        graphics.nextStratum();
        picker.draw(graphics, mouseX, mouseY, partialTick, height);
        if (picker.overHex(mouseX, mouseY)) {
            graphics.requestCursor(CursorTypes.IBEAM);
        } else if (picker.contains(mouseX, mouseY)) {
            graphics.requestCursor(CursorTypes.POINTING_HAND);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        if (!picker.isOpen()) {
            return super.mouseClicked(event, doubled);
        }
        // Like a menu: a click anywhere else only closes it.
        if (!picker.contains(event.x(), event.y())) {
            picker.close();
            setFocused(null);
            return true;
        }
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            if (picker.overHex(event.x(), event.y())) {
                setFocused(pingCustomInput.widget());
                pingCustomInput.widget().mouseClicked(event, doubled);
                setDragging(true);
            } else {
                setFocused(null);
                picker.press(event.x(), event.y());
            }
        }
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        return picker.isOpen() && picker.drag(event.x(), event.y())
                || super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        return picker.isOpen() && picker.release() || super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaX, double deltaY) {
        if (picker.isOpen()) {
            picker.close();
            setFocused(null);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, deltaX, deltaY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        // Escape and Enter shut the picker rather than the screen.
        if (picker.isOpen() && (event.isEscape() || event.isConfirmation())) {
            picker.close();
            setFocused(null);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    protected void onTabChanged(Tab tab) {
        super.onTabChanged(tab);
        picker.close();
    }

    @Override
    protected boolean tabMouseClicked(Tab tab, MouseButtonEvent event, boolean doubled) {
        if (tab == Tab.PINGS && event.button() == InputConstants.MOUSE_BUTTON_LEFT && overPingSwatch(event.x(), event.y())) {
            setFocused(null);
            picker.open(pingSwatch[0], pingSwatch[1], SporeTheme.CONTROL_H, width, height,
                    PingPalette.own(Minecraft.getInstance().getUser().getProfileId()));
            return true;
        }
        return super.tabMouseClicked(tab, event, doubled);
    }

    private boolean overPingSwatch(double x, double y) {
        return pingSwatch != null
                && SporeDraw.inside((int) x, (int) y, pingSwatch[0], pingSwatch[1], 20, SporeTheme.CONTROL_H);
    }

    /** Where the swatch that opens the picker was last drawn, or null; for the client gametest. */
    public int[] pingSwatchForTest() {
        return pingSwatch;
    }

    /** The open picker's square and strip, or null; for the client gametest. */
    public int[] pickerForTest() {
        return picker.isOpen() ? picker.areas() : null;
    }

    /** The middle of the open picker's hex field; for the client gametest. */
    public int[] pickerHexForTest() {
        return picker.hexMiddle();
    }

    /** A row's label, after whatever banners go above the row. */
    private Component row(String name) {
        banners.at(name);
        return RelayLang.text("relay.config." + name);
    }

    // ------------------------------------------------------------- Pings

    /** The custom colour's row: the way to pay for it, or that it has been paid for. */
    private void drawUnlockRow(Body body) {
        unlockRow = null;
        if (TeamLocatorClient.RELAY.hasCustomColor()) {
            drawUnlocked(body);
            return;
        }
        RelaySettings relay = config.relaySettings;
        if (relay == null || relay.supportLink == null || relay.supportLink.isBlank()) {
            return;
        }
        Component title = row("ping_unlock");
        Component action = RelayLang.text("relay.config.ping_unlock.button");
        unlockRow = new int[] {body.controlX(), body.y() - 4};
        body.button(title, action,
                RelayLang.text("relay.config.ping_unlock.desc", relay.supportMinimum()),
                Math.max(70, body.font().width(action) + 16), () -> true, () -> LinkButton.opener.accept(
                        relay.supportLinkFor(Minecraft.getInstance().getUser().getProfileId())));
    }

    private void drawUnlocked(Body body) {
        Component title = row("ping_unlock");
        body.hoverControlRow();
        body.graphics().text(body.font(), title, body.x(), body.controlLabelY(), SporeTheme.LABEL_COLOR, false);
        Component unlocked = RelayLang.text("relay.config.ping_unlock.unlocked");
        body.graphics().text(body.font(), unlocked,
                body.controlX() + SporeTheme.CONTROL_W - body.font().width(unlocked),
                body.controlLabelY(), STATUS_GREEN, false);
        body.tooltipFor(body.x(), body.controlLabelY() - 2, body.x() + body.font().width(title),
                body.controlLabelY() + 10, RelayLang.text("relay.config.ping_unlock.unlocked.desc"));
        body.advance(SporeTheme.ROW_HEIGHT + 2);
    }

    /** Where the unlock button was last drawn, or null if it was not; for the client gametest. */
    public int[] unlockButtonForTest() {
        return unlockRow;
    }

    private void drawPings(Body body) {
        body.section(row("section.general"));
        body.toggle(row("show_pings"), config.showPings, null, on -> {
            config.showPings = on;
            config.save();
        });
        body.toggle(row("pings_through_walls"), config.pingsThroughWalls,
                RelayLang.text("relay.config.pings_through_walls.desc"), on -> {
                    config.pingsThroughWalls = on;
                    config.save();
                });
        body.toggle(row("ping_sound"), config.mapPingSound,
                RelayLang.text("relay.config.ping_sound.desc"), on -> {
                    config.mapPingSound = on;
                    config.save();
                });
        body.slider(row("ping_duration"), config.pingDisplaySeconds,
                SporeSlider.LIFETIME_STEPS, null, value -> {
                    config.pingDisplaySeconds = value;
                    config.save();
                });
        body.slider(row("ping_cooldown"), config.mapPingCooldownSeconds,
                SporeSlider.DURATION_STEPS_WITH_NONE,
                RelayLang.text("relay.config.ping_cooldown.desc"), value -> {
                    config.mapPingCooldownSeconds = value;
                    config.save();
                });

        // Ping colour: the five the account's UUID produces, and a sixth of their own for a
        // player who has paid for it. The colours have no names, so each
        // row is its own hex value and the swatch beside the control shows the current pick --
        // the old "2 / 5" told you nothing about what you were choosing.
        pingSwatch = null;
        List<String> palette = pingPalette();
        if (!palette.isEmpty()) {
            boolean unlocked = TeamLocatorClient.RELAY.hasCustomColor();
            int selected = unlocked && config.pingColorIndex == PingPalette.CUSTOM ? PingPalette.CUSTOM
                    : config.pingColorIndex < palette.size() ? Math.max(0, config.pingColorIndex) : 0;
            // Each row is its own hex value, written in the colour it names, so the list shows the
            // colours themselves rather than five codes to decode.
            List<SporeDropdown.Entry<Integer>> colors = new java.util.ArrayList<>();
            for (int i = 0; i < palette.size(); i++) {
                colors.add(new SporeDropdown.Entry<>(i, palette.get(i))
                        .withColor(PingPalette.argb(palette.get(i))));
            }
            String chosen = selected == PingPalette.CUSTOM
                    ? PingPalette.own(Minecraft.getInstance().getUser().getProfileId()) : palette.get(selected);
            if (unlocked) {
                colors.add(new SporeDropdown.Entry<>(PingPalette.CUSTOM,
                        RelayLang.text("relay.config.ping_color.custom").getString())
                        .withColor(PingPalette.argb(config.pingCustomColor)));
            }
            pingColor.setEntries(colors);
            body.dropdown(row("ping_color"), pingColor, selected,
                    RelayLang.text("relay.config.ping_color.desc"));

            // Back up over the row the dropdown just advanced past, so the swatch lands beside
            // the control rather than under the next row, then up one more pixel. It sits just
            // before the dropdown's left edge, since the dropdown ends at the panel's padding.
            int swatchX = body.controlX() - 6 - 20;
            int swatchY = body.y() - (SporeTheme.ROW_HEIGHT + 2) - 5;
            drawSwatch(body, swatchX, swatchY, PingPalette.argb(chosen));
            // Only while it is in view: scrolled under the tabs or the footer it takes no click.
            if (selected == PingPalette.CUSTOM && swatchY >= body.viewTop()
                    && swatchY + SporeTheme.CONTROL_H <= body.viewBottom()) {
                pingSwatch = new int[] {swatchX, swatchY};
                if (overPingSwatch(body.mouseX(), body.mouseY())) {
                    body.graphics().requestCursor(CursorTypes.POINTING_HAND);
                }
            }
        }
        drawUnlockRow(body);

        body.section(row("section.ping_wheel"));
        body.toggle(row("ping_wheel_enabled"), config.pingWheelEnabled,
                RelayLang.text("relay.config.ping_wheel_enabled.desc"), on -> {
                    config.pingWheelEnabled = on;
                    config.save();
                });
        boolean wheel = config.pingWheelEnabled;
        body.toggle(row("ping_wheel_sneak_close"), config.pingWheelSneakClose,
                wheel, RelayLang.text("relay.config.ping_wheel_sneak_close.desc"), on -> {
                    config.pingWheelSneakClose = on;
                    config.save();
                });
        body.toggle(row("ping_wheel_snapback"),
                config.pingWheelCentreSnapback, wheel,
                RelayLang.text("relay.config.ping_wheel_snapback.desc"), on -> {
                    config.pingWheelCentreSnapback = on;
                    config.save();
                });
        body.slider(row("ping_wheel_snap"), config.pingWheelSnapDistance,
                TeamConfig.PING_WHEEL_SNAP_MIN, TeamConfig.PING_WHEEL_SNAP_MAX, "px",
                RelayLang.text("relay.config.ping_wheel_snap.desc"), wheel, value -> {
                    config.pingWheelSnapDistance = value;
                    config.save();
                });

        body.section(row("section.escape_tunnel"));
        body.toggle(row("tunnel_snapping"), config.escapeTunnelSnapping,
                RelayLang.text("relay.config.tunnel_snapping.desc"), on -> {
                    config.escapeTunnelSnapping = on;
                    config.save();
                });
        body.slider(row("tunnel_snap_range"), config.escapeTunnelSnapRange,
                TeamConfig.ESCAPE_TUNNEL_SNAP_MIN, TeamConfig.ESCAPE_TUNNEL_SNAP_MAX, " blocks",
                RelayLang.text("relay.config.tunnel_snap_range.desc"), config.escapeTunnelSnapping,
                value -> {
                    config.escapeTunnelSnapRange = value;
                    config.save();
                });
        body.slider(row("tunnel_clear_blocks"), config.escapeTunnelClearBlocks,
                5, 100, " blocks", RelayLang.text("relay.config.tunnel_clear_blocks.desc"), true,
                value -> {
                    // In fives: the slider picks any whole number along it.
                    config.escapeTunnelClearBlocks = Math.clamp(Math.round(value / 5.0f) * 5, 5, 100);
                    config.save();
                });
    }

    // ------------------------------------------------------------- Toasts

    private void drawToasts(Body body) {
        body.section(row("section.general"));
        body.toggle(row("custom_toasts"), config.customToasts,
                RelayLang.text("relay.config.custom_toasts.desc"), on -> {
                    config.customToasts = on;
                    config.save();
                    // One in the new style, so the switch shows what it changed.
                    RelayToasts.preview();
                });

        body.section(row("section.shown_toasts"));
        for (RelayToasts.Kind kind : RelayToasts.Kind.values()) {
            banners.at(kind.labelKey.substring(kind.labelKey.indexOf("config.") + 7));
            body.toggle(RelayLang.text(kind.labelKey), RelayToasts.enabled(kind), null, on -> {
                RelayToasts.setEnabled(kind, on);
                config.save();
            });
        }
    }

    // ------------------------------------------------------------- General

    /** Relay chat, and where group messages go. */
    private void drawChat(Body body) {
        body.section(row("section.chat"));
        body.toggle(row("chat_enabled"), config.chatEnabled,
                RelayLang.text("relay.config.chat_enabled.desc"), on -> {
                    config.chatEnabled = on;
                    config.save();
                });
        body.textBox(row("chat_prefix"), chatPrefixInput, 60,
                RelayLang.text("relay.config.chat_prefix.desc"));

        body.section(row("section.groups"));
        defaultGroupChat.setEntries(List.of(
                new SporeDropdown.Entry<>(TeamConfig.DefaultGroupChat.LAST_SENT,
                        RelayLang.text("relay.config.default_group_chat.last_sent").getString(), null,
                        RelayLang.text("relay.config.default_group_chat.last_sent.desc").getString()),
                new SporeDropdown.Entry<>(TeamConfig.DefaultGroupChat.LAST_RECEIVED,
                        RelayLang.text("relay.config.default_group_chat.last_received").getString(), null,
                        RelayLang.text("relay.config.default_group_chat.last_received.desc").getString())));
        body.dropdown(row("default_group_chat"), defaultGroupChat,
                config.defaultGroupChat, RelayLang.text("relay.config.default_group_chat.desc"));
    }

    /** Group chat in Minecraft chat, and who may invite this player. */
    private void drawGroups(Body body) {
        body.section(row("section.chat"));
        chatForwarding.setEntries(List.of(
                new SporeDropdown.Entry<>(TeamConfig.ChatForwarding.ENABLED,
                        RelayLang.text("relay.config.group_chat_forwarding.enabled").getString()),
                new SporeDropdown.Entry<>(TeamConfig.ChatForwarding.DISABLED,
                        RelayLang.text("relay.config.group_chat_forwarding.disabled").getString()),
                new SporeDropdown.Entry<>(TeamConfig.ChatForwarding.MENTIONS_ONLY,
                        RelayLang.text("relay.config.group_chat_forwarding.mentions").getString(), null,
                        RelayLang.text("relay.config.group_chat_forwarding.mentions.desc").getString())));
        body.dropdown(row("group_chat_forwarding"), chatForwarding, config.chatForwarding,
                RelayLang.text("relay.config.group_chat_forwarding.desc"));

        body.section(row("section.permissions"));
        permissionSync.setEntries(java.util.Arrays.stream(TeamConfig.PermissionSync.values()).map(value -> {
            String key = "relay.config.permission_sync." + value.name().toLowerCase(java.util.Locale.ROOT);
            return new SporeDropdown.Entry<>(value, RelayLang.text(key).getString(), null,
                    RelayLang.text(key + ".desc").getString());
        }).toList());
        body.dropdown(row("permission_sync"), permissionSync, config.permissionSync,
                RelayLang.text("relay.config.permission_sync.desc"));

        body.section(row("section.invites"));
        invitesFrom.setEntries(List.of(
                new SporeDropdown.Entry<>(TeamConfig.InvitesFrom.EVERYONE,
                        RelayLang.text("relay.config.invites_from.everyone").getString()),
                new SporeDropdown.Entry<>(TeamConfig.InvitesFrom.MUTUAL_SERVERS,
                        RelayLang.text("relay.config.invites_from.mutual").getString(), null,
                        RelayLang.text("relay.config.invites_from.mutual.desc").getString()),
                new SporeDropdown.Entry<>(TeamConfig.InvitesFrom.NO_ONE,
                        RelayLang.text("relay.config.invites_from.no_one").getString())));
        body.dropdown(row("invites_from"), invitesFrom, config.invitesFrom,
                RelayLang.text("relay.config.invites_from.desc"));

        body.section(row("section.groups_button"));
        body.toggle(row("groups_button"), config.groupsButton,
                RelayLang.text("relay.config.groups_button.desc"), on -> {
                    config.groupsButton = on;
                    config.save();
                });
        buttonCorner.setEnumEntries(TeamConfig.ButtonCorner.values(), value -> RelayLang.text(
                "relay.config.groups_button_position." + value.name().toLowerCase(java.util.Locale.ROOT)).getString());
        buttonCorner.setEnabled(config.groupsButton);
        body.dropdown(row("groups_button_position"), buttonCorner,
                config.groupsButtonPosition, RelayLang.text("relay.config.groups_button_position.desc"));
    }

    /** The buttons that act on the whole mod. */
    private void drawGeneral(Body body) {
        Component reconnect = row("force_reconnect");
        Component reset = row("reset");
        int reconnectWidth = body.font().width(reconnect) + 20;
        int resetWidth = body.font().width(reset) + 20;
        int left = body.x();
        int resetLeft = left + reconnectWidth + 6;
        int top = body.y();
        generalButtons = new int[][] {{left, top}, {resetLeft, top}};
        MenuControls.drawButton(body, left, top, reconnectWidth, reconnect, MenuControls.Tone.PLAIN,
                TeamLocatorClient.RELAY::reconnect);
        MenuControls.drawButton(body, resetLeft, top, resetWidth, reset, MenuControls.Tone.DANGER,
                this::askToReset);
        body.tooltipFor(left, top, left + reconnectWidth, top + SporeTheme.CONTROL_H,
                RelayLang.text("relay.config.force_reconnect.desc"));
        body.advance(SporeTheme.ROW_HEIGHT + 2);
    }

    /** Where Force Reconnection and Reset to Default were last drawn; for the client gametest. */
    public int[][] generalButtonsForTest() {
        return generalButtons;
    }

    private void drawLocations(Body body) {
        body.section(row("section.sharing"));
        body.toggle(row("share_location"), config.globalShareEnabled,
                RelayLang.text("relay.config.share_location.desc"), on -> {
                    config.globalShareEnabled = on;
                    config.save();
                    TeamLocatorClient.syncToServer();
                });
        body.toggle(row("share_armor"), config.shareArmor,
                RelayLang.text("relay.config.share_armor.desc"), on -> {
                    config.shareArmor = on;
                    config.save();
                    TeamLocatorClient.syncToServer();
                });
        body.toggle(row("share_health"), config.shareHealth,
                RelayLang.text("relay.config.share_health.desc"), on -> {
                    config.shareHealth = on;
                    config.save();
                    TeamLocatorClient.syncToServer();
                });

        drawMarkerSection(body);

        body.section(row("section.path_finding"));
        pathFinding.setEnumEntries(TeamConfig.PathFindingMode.values(),
                value -> RelayLang.text(switch (value) {
                    case ALWAYS -> "relay.config.path_finding.always";
                    case KEYBIND -> "relay.config.path_finding.keybind";
                    default -> "relay.config.path_finding.underground";
                }).getString());
        body.dropdown(row("path_finding"), pathFinding,
                config.pathFindingMode, null);
        pathPearls.setEnumEntries(TeamConfig.PathPearls.values(),
                value -> RelayLang.text(switch (value) {
                    case ON -> "relay.config.path_pearls.on";
                    case OFF -> "relay.config.path_pearls.off";
                    default -> "relay.config.path_pearls.auto";
                }).getString());
        body.dropdown(row("path_pearls"), pathPearls, config.pathPearls,
                null);

    }

    /**
     * The in-world teammate markers. A section of the General page rather than
     * a tab of its own: five rows is not enough to justify one, and they sit
     * naturally under the sharing settings that decide whether there is
     * anything to mark.
     */
    private void drawMarkerSection(Body body) {
        body.section(row("section.player_marker"));
        body.toggle(row("player_markers_enabled"),
                config.playerMarkersEnabled,
                RelayLang.text("relay.config.player_markers_enabled.desc"), on -> {
                    config.playerMarkersEnabled = on;
                    config.save();
                });

        // Xaero drawing the markers makes this mod's own sizing and opacity
        // settings inert; say so on the row rather than leaving controls that
        // quietly do nothing.
        boolean xaeroDraws = config.useXaeroInWorldIcons && XaeroCompat.isMinimapInstalled();
        boolean usable = !xaeroDraws && config.playerMarkersEnabled;
        Component note = xaeroDraws ? RelayLang.text("relay.config.player_marker_size.xaero") : null;

        body.slider(row("player_marker_size"), config.playerMarkerSize,
                TeamConfig.MARKER_SIZE_MIN, TeamConfig.MARKER_SIZE_MAX, "px",
                note != null ? note : RelayLang.text("relay.config.player_marker_size.desc"),
                usable, value -> {
                    config.playerMarkerSize = value;
                    config.save();
                });
        body.slider(row("player_marker_opacity"),
                config.playerMarkerIdleOpacity, TeamConfig.MARKER_OPACITY_MIN,
                TeamConfig.MARKER_OPACITY_MAX, "%",
                note != null ? note : RelayLang.text("relay.config.player_marker_opacity.desc"),
                usable, value -> {
                    config.playerMarkerIdleOpacity = value;
                    config.save();
                });
        body.slider(row("player_marker_hide"),
                config.playerMarkerHideDistance, TeamConfig.MARKER_HIDE_MIN,
                TeamConfig.MARKER_HIDE_MAX, "m",
                note != null ? note : RelayLang.text("relay.config.player_marker_hide.desc"),
                usable, value -> {
                    config.playerMarkerHideDistance = value;
                    config.save();
                });
        drawMaxDistanceRow(body, usable, note);
        body.toggle(row("player_marker_show_distance"),
                config.playerMarkerShowDistance,
                RelayLang.text("relay.config.player_marker_show_distance.desc"), on -> {
                    config.playerMarkerShowDistance = on;
                    config.save();
                });
    }

    // ----------------------------------------------------------------- HUD

    private void drawHud(Body body) {
        body.section(row("section.hud"));
        body.toggle(row("hud_enabled"), config.hudEnabled,
                RelayLang.text("relay.config.hud_enabled.desc"), on -> {
                    config.hudEnabled = on;
                    config.save();
                });

        drawPositionRow(body);
        drawScaleRow(body);

        hudAlign.setEnumEntries(TeamConfig.HudAlign.values(),
                value -> hudAlignLabel(value).getString());
        body.dropdown(row("hud_align"), hudAlign, config.hudAlign, null);

        body.toggle(row("hud_grow_up"), config.hudGrowUp,
                RelayLang.text("relay.config.hud_grow_up.desc"), on -> {
                    config.hudGrowUp = on;
                    config.save();
                });
        body.toggle(row("hud_show_coords"), config.hudShowCoords, null,
                on -> {
                    config.hudShowCoords = on;
                    config.save();
                });
        body.toggle(row("hud_shorten_coords"), config.hudShortenCoords, config.hudShowCoords,
                RelayLang.text("relay.config.hud_shorten_coords.desc"), on -> {
                    config.hudShortenCoords = on;
                    config.save();
                });
        body.toggle(row("hud_show_health"), config.hudShowHealth,
                RelayLang.text("relay.config.hud_show_health.desc"), on -> {
                    config.hudShowHealth = on;
                    config.save();
                });

        armorDisplay.setEnumEntries(new TeamConfig.ArmorDisplay[] {TeamConfig.ArmorDisplay.ALL,
                        TeamConfig.ArmorDisplay.OFF, TeamConfig.ArmorDisplay.LOWEST},
                value -> armorDisplayLabel(value).getString());
        body.dropdown(row("hud_show_armor"), armorDisplay,
                config.hudArmorDisplay, null);

        // Durability only means anything while armor is being shown at all.
        durabilityDisplay.setEnumEntries(TeamConfig.DurabilityDisplay.values(),
                value -> durabilityDisplayLabel(value).getString());
        // No reason text: the row's own description already says what this
        // depends on, and the original had none either.
        durabilityDisplay.setEnabled(config.hudArmorDisplay != TeamConfig.ArmorDisplay.OFF);
        body.dropdown(row("hud_durability"), durabilityDisplay,
                config.hudDurabilityDisplay, RelayLang.text("relay.config.hud_durability.desc"));

        body.section(row("section.hud_colors"));
        drawColorRow(body, "relay.config.hud_primary_color", primaryColorInput,
                config.hudPrimaryArgb());
        drawColorRow(body, "relay.config.hud_secondary_color", secondaryColorInput,
                config.hudSecondaryArgb());
    }

    /**
     * The HUD's position: two half-width sliders on one row.
     *
     * <p>Drawn by hand because it is two controls sharing a label, which no
     * row helper describes. The halves are measured from the control column
     * so they end where every other control does.
     */
    private void drawPositionRow(Body body) {
        banners.at("hud_position");
        body.hoverControlRow();
        body.graphics().text(body.font(), RelayLang.text("relay.config.hud_position"),
                body.x(), body.controlLabelY(), SporeTheme.LABEL_COLOR, false);

        int half = (SporeTheme.CONTROL_W - 6) / 2;
        int leftX = body.controlX();
        int rightX = leftX + half + 6;
        int top = body.y() - 4;

        SporeSlider.bar(body.graphics(), body.font(), leftX, top, half, config.hudX,
                "X " + Math.round(config.hudX * 100) + "%", true, body.mouseX(), body.mouseY());
        body.addSliderZone(leftX, top, half, px -> {
            config.hudX = Math.clamp((double) (px - leftX) / half, 0.0, 1.0);
            config.save();
        });

        SporeSlider.bar(body.graphics(), body.font(), rightX, top, half, config.hudY,
                "Y " + Math.round(config.hudY * 100) + "%", true, body.mouseX(), body.mouseY());
        body.addSliderZone(rightX, top, half, px -> {
            config.hudY = Math.clamp((double) (px - rightX) / half, 0.0, 1.0);
            config.save();
        });

        body.tooltipFor(body.x(), body.controlLabelY() - 2,
                body.x() + body.font().width(RelayLang.text("relay.config.hud_position")),
                body.controlLabelY() + 10, RelayLang.text("relay.config.hud_position.desc"));
        body.advance(SporeTheme.ROW_HEIGHT + 2);
    }

    /** HUD scale, which runs 0.5..2.0 rather than over a list of steps. */
    /** The furthest a marker is shown, in steps of thousands of blocks, ending in no limit. */
    private void drawMaxDistanceRow(Body body, boolean usable, Component note) {
        Component title = row("player_marker_max");
        body.hoverControlRow();
        body.graphics().text(body.font(), title, body.x(), body.controlLabelY(),
                usable ? SporeTheme.LABEL_COLOR : SporeTheme.MUTED_COLOR, false);

        int[] steps = TeamConfig.MARKER_MAX_STEPS;
        int thousands = config.playerMarkerMaxThousands;
        double fraction = (double) SporeSlider.nearestStep(steps, thousands) / (steps.length - 1);
        int barX = body.controlX();
        int top = body.y() - 4;
        maxDistanceBar = new int[] {barX, top};
        SporeSlider.bar(body.graphics(), body.font(), barX, top, SporeTheme.CONTROL_W,
                usable ? fraction : 0.0,
                thousands == 0 ? RelayLang.text("relay.config.player_marker_max.unlimited").getString()
                        : thousands + "km",
                usable, usable ? body.mouseX() : -1, body.mouseY());
        if (usable) {
            body.addSliderZone(barX, top, SporeTheme.CONTROL_W, px -> {
                config.playerMarkerMaxThousands = SporeSlider.pick(px, barX, SporeTheme.CONTROL_W, steps);
                config.save();
            });
        }
        body.tooltipFor(body.x(), body.controlLabelY() - 2, body.x() + body.font().width(title),
                body.controlLabelY() + 10,
                note != null ? note : RelayLang.text("relay.config.player_marker_max.desc"));
        body.advance(SporeTheme.ROW_HEIGHT + 2);
    }

    /** Where the Maximum Distance slider was last drawn, as left and top; for the client gametest. */
    public int[] maxDistanceBarForTest() {
        return maxDistanceBar;
    }

    private void drawScaleRow(Body body) {
        banners.at("hud_scale");
        body.hoverControlRow();
        body.graphics().text(body.font(), RelayLang.text("relay.config.hud_scale"),
                body.x(), body.controlLabelY(), SporeTheme.LABEL_COLOR, false);

        int barX = body.controlX();
        int top = body.y() - 4;
        SporeSlider.bar(body.graphics(), body.font(), barX, top, SporeTheme.CONTROL_W,
                (config.hudScale - 0.5) / 1.5, SporeSlider.formatScale(config.hudScale), true,
                body.mouseX(), body.mouseY());
        body.addSliderZone(barX, top, SporeTheme.CONTROL_W, px -> {
            double f = Math.clamp((double) (px - barX) / SporeTheme.CONTROL_W, 0.0, 1.0);
            // Quarter steps, so the value lands on round numbers instead of 1.37x.
            config.hudScale = Math.round((0.5 + f * 1.5) * 20.0) / 20.0;
            config.save();
        });
        body.tooltipFor(body.x(), body.controlLabelY() - 2,
                body.x() + body.font().width(RelayLang.text("relay.config.hud_scale")),
                body.controlLabelY() + 10, RelayLang.text("relay.config.hud_scale.desc"));
        body.advance(SporeTheme.ROW_HEIGHT + 2);
    }

    /** A hex colour field with a live swatch beside it. */
    private void drawColorRow(Body body, String labelKey, SporeTextBox box, int argb) {
        banners.at(labelKey.substring("relay.config.".length()));
        body.textBox(RelayLang.text(labelKey), box, 70, RelayLang.text(labelKey + ".desc"));

        // Back up over the row the text box just advanced past, so the swatch
        // lands beside it rather than under the next one. The box ends at the
        // panel's padding, so the swatch sits on its left.
        int swatchX = body.controlX(70) - 8 - 20;
        int swatchY = body.y() - SporeTheme.ROW_HEIGHT - 2 - 4;
        drawSwatch(body, swatchX, swatchY, argb);
    }

    /** A colour in a white edge, rounded like the controls it sits beside. */
    private static void drawSwatch(Body body, int x, int y, int argb) {
        // The colour takes the same radius as the white edge around it, not one less: the
        // pixel of inset is already what makes that edge visible, and stepping the radius
        // too would cancel it exactly at the corners.
        SporeDraw.roundedFill(body.graphics(), x, y, x + 20, y + SporeTheme.CONTROL_H,
                SporeTheme.CONTROL_RADIUS, 0xFFFFFFFF);
        SporeDraw.roundedFill(body.graphics(), x + 1, y + 1, x + 19, y + SporeTheme.CONTROL_H - 1,
                SporeTheme.CONTROL_RADIUS, argb);
    }

    // -------------------------------------------------------- Integrations

    private void drawIntegrations(Body body) {
        boolean minimap = XaeroCompat.isMinimapInstalled();
        boolean worldMap = XaeroCompat.isWorldMapInstalled();

        body.section(row("section.xaero"));

        // Each control is disabled when the mod that acts on it is absent, so
        // a setting that could not possibly do anything reads as unavailable
        // rather than broken. The two have different requirements: the
        // map-icon flag is honoured by both Xaero trackers, while the
        // in-world icon is enforced by a mixin into the minimap's renderer.
        body.toggle(row("xaero_map_icons"), config.xaeroMapIcons,
                minimap || worldMap,
                minimap || worldMap ? null : RelayLang.text("relay.config.integration.missing"),
                on -> {
                    config.xaeroMapIcons = on;
                    config.save();
                });
        body.toggle(row("xaero_markers"), config.useXaeroInWorldIcons,
                minimap,
                minimap ? RelayLang.text("relay.config.xaero_markers.desc")
                        : RelayLang.text("relay.config.integration.missing"),
                on -> {
                    config.useXaeroInWorldIcons = on;
                    config.save();
                });
    }

    // --------------------------------------------------------------- Trust

    // ------------------------------------------------------------- helpers

    /** The five colours for the signed-in account, or empty if there is not one yet. */
    private static List<String> pingPalette() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getUser() == null || mc.getUser().getProfileId() == null) {
            return List.of();
        }
        return PingPalette.forPlayer(mc.getUser().getProfileId());
    }

    private Component hudAlignLabel(TeamConfig.HudAlign align) {
        String key = switch (align) {
            case CENTER -> "relay.config.hud_align.center";
            case RIGHT -> "relay.config.hud_align.right";
            case TABLE -> "relay.config.hud_align.table";
            default -> "relay.config.hud_align.left";
        };
        return RelayLang.text(key);
    }

    private Component armorDisplayLabel(TeamConfig.ArmorDisplay display) {
        return RelayLang.text("relay.config.hud_show_armor." + switch (display) {
            case ALL -> "enabled";
            case OFF -> "disabled";
            case LOWEST -> "lowest";
        });
    }

    private Component durabilityDisplayLabel(TeamConfig.DurabilityDisplay display) {
        String key = switch (display) {
            case BAR -> "bar";
            case NUMBER_ONLY -> "number_only";
            case BOTH -> "both";
        };
        return RelayLang.text("relay.config.hud_durability." + key);
    }

}
