package dev.spog.teamlocator.client.gui;

import dev.spog.spore.ui.screen.SporeConfigScreen;
import dev.spog.spore.ui.screen.SporeTab;
import dev.spog.spore.ui.theme.SporeDraw;
import dev.spog.spore.ui.theme.SporeTheme;
import dev.spog.spore.ui.widget.SporeButton;
import dev.spog.spore.ui.widget.SporeDropdown;
import dev.spog.spore.ui.widget.SporeSlider;
import dev.spog.spore.ui.widget.SporeTextBox;
import dev.spog.teamlocator.client.PingPalette;
import dev.spog.teamlocator.client.RelayLang;
import dev.spog.teamlocator.client.RelayToasts;
import dev.spog.teamlocator.client.Skins;
import dev.spog.teamlocator.client.TeamLocatorClient;
import dev.spog.teamlocator.client.compat.xaero.XaeroCompat;
import dev.spog.teamlocator.client.config.TeamConfig;
import dev.spog.teamlocator.client.config.TrustEntry;
import dev.spog.teamlocator.client.net.NameLookup;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.gui.cursor.StandardCursors;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.util.DefaultSkinHelper;
import net.minecraft.entity.player.SkinTextures;
import net.minecraft.screen.ScreenTexts;
import net.minecraft.text.Text;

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
    /** Which page is showing. */
    public enum Tab implements SporeTab {
        GENERAL("relay.config.tab.general"),
        HUD("relay.config.tab.hud"),
        PINGS("relay.config.tab.pings"),
        TOASTS("relay.config.tab.toasts"),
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

    private final SporeDropdown<TeamConfig.HudAlign> hudAlign;
    private final SporeDropdown<TeamConfig.ArmorDisplay> armorDisplay;
    private final SporeDropdown<TeamConfig.DurabilityDisplay> durabilityDisplay;
    private final SporeDropdown<TeamConfig.Mode> activeMode;
    private final SporeDropdown<Integer> pingColor;
    private final SporeDropdown<TeamConfig.PathFindingMode> pathFinding;
    private final SporeDropdown<TeamConfig.PathPearls> pathPearls;

    private final SporeTextBox nameInput;
    private final SporeTextBox chatPrefixInput;
    private final SporeTextBox primaryColorInput;
    private final SporeTextBox secondaryColorInput;

    /** Set by a row's remove X and consumed on the next draw; see {@link #drawRemoveX}. */
    private TrustEntry pendingRemoval;

    /** The result of the last name lookup, shown beside the Add button. */
    private Text addStatus;
    private int addStatusColor;

    public TeamLocatorConfigScreen(Screen parent, TeamConfig config) {
        super(parent, Text.literal("Relay"), Tab.values(), Tab.GENERAL);
        this.parent = parent;
        this.config = config;

        var font = MinecraftClient.getInstance().textRenderer;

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
        // Remembered for this server, so the next join restores it, and pushed to the relay now:
        // switching lists changes who we share with, and without the push the relay kept the old
        // list's sharing set until something else -- a Sharing switch -- happened to sync.
        activeMode = new SporeDropdown<>(value -> {
            config.chooseActiveMode(value);
            TeamLocatorClient.syncToServer();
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

        chatPrefixInput = new SporeTextBox(font, 60, RelayLang.text("relay.config.chat_prefix"),
                value -> {
                    config.chatPrefix = value;
                    config.save();
                });
        chatPrefixInput.setMaxLength(1);
        chatPrefixInput.setValue(config.chatPrefix);

        nameInput = new SporeTextBox(font, 130, RelayLang.text("relay.config.add_player"), value -> {
        });
        nameInput.setMaxLength(16);
        nameInput.setHint(RelayLang.text("relay.config.add_player"));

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

    private SporeTextBox colorBox(net.minecraft.client.font.TextRenderer font, String initial,
            String key, java.util.function.Consumer<String> onChange) {
        SporeTextBox box = new SporeTextBox(font, 70, RelayLang.text(key), onChange);
        box.setMaxLength(7);
        box.setValue(initial);
        return box;
    }

    @Override
    protected void init() {
        super.init();
        register(chatPrefixInput);
        register(nameInput);
        register(primaryColorInput);
        register(secondaryColorInput);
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

    @Override
    protected Text footerButtonLabel() {
        return RelayLang.text("relay.config.reset");
    }

    @Override
    protected SporeButton.Style footerButtonStyle() {
        return SporeButton.Style.DANGER;
    }

    /**
     * Reset to Default, once confirmed: every setting goes back to its default and the trust lists
     * stay. The screen is rebuilt on the same tab, since its text boxes hold the old values.
     */
    @Override
    protected void onFooterButton() {
        confirm(RelayLang.text("relay.config.reset.confirm"),
                RelayLang.text("relay.config.reset.confirm_button"), this::resetToDefault);
    }

    /** Presses Reset to Default, for the tests, which screenshot the question it asks. */
    public void askToResetForTest() {
        onFooterButton();
    }

    /** What Reset to Default does once confirmed; public for the tests, which skip the question. */
    public void resetToDefault() {
        config.resetSettings();
        config.save();
        TeamLocatorClient.syncToServer();
        TeamLocatorConfigScreen fresh = new TeamLocatorConfigScreen(parent, config);
        fresh.setActiveTab(activeTab());
        MinecraftClient.getInstance().setScreen(fresh);
    }

    @Override
    protected void drawTab(Body body, Tab tab) {
        switch (tab) {
            case GENERAL -> drawGeneral(body);
            case HUD -> drawHud(body);
            case PINGS -> drawPings(body);
            case TOASTS -> drawToasts(body);
            case INTEGRATIONS -> drawIntegrations(body);
            case TRUST -> drawTrust(body);
        }
    }

    // ------------------------------------------------------------- Pings

    private void drawPings(Body body) {
        body.section(RelayLang.text("relay.config.section.general"));
        body.toggle(RelayLang.text("relay.config.show_pings"), config.showPings, null, on -> {
            config.showPings = on;
            config.save();
        });
        body.toggle(RelayLang.text("relay.config.pings_through_walls"), config.pingsThroughWalls,
                RelayLang.text("relay.config.pings_through_walls.desc"), on -> {
                    config.pingsThroughWalls = on;
                    config.save();
                });
        body.toggle(RelayLang.text("relay.config.ping_sound"), config.mapPingSound,
                RelayLang.text("relay.config.ping_sound.desc"), on -> {
                    config.mapPingSound = on;
                    config.save();
                });
        body.slider(RelayLang.text("relay.config.ping_duration"), config.pingDisplaySeconds,
                SporeSlider.LIFETIME_STEPS, null, value -> {
                    config.pingDisplaySeconds = value;
                    config.save();
                });
        body.slider(RelayLang.text("relay.config.ping_cooldown"), config.mapPingCooldownSeconds,
                SporeSlider.DURATION_STEPS_WITH_NONE,
                RelayLang.text("relay.config.ping_cooldown.desc"), value -> {
                    config.mapPingCooldownSeconds = value;
                    config.save();
                });

        // Ping colour: the five the account's UUID produces. The colours have no names, so each
        // row is its own hex value and the swatch beside the control shows the current pick --
        // the old "2 / 5" told you nothing about what you were choosing.
        List<String> palette = pingPalette();
        if (!palette.isEmpty()) {
            int selected = Math.floorMod(config.pingColorIndex, palette.size());
            // Each row is its own hex value, written in the colour it names, so the list shows the
            // colours themselves rather than five codes to decode.
            List<SporeDropdown.Entry<Integer>> colors = new java.util.ArrayList<>();
            for (int i = 0; i < palette.size(); i++) {
                colors.add(new SporeDropdown.Entry<>(i, palette.get(i))
                        .withColor(PingPalette.argb(palette.get(i))));
            }
            pingColor.setEntries(colors);
            body.dropdown(RelayLang.text("relay.config.ping_color"), pingColor, selected,
                    RelayLang.text("relay.config.ping_color.desc"));

            // Back up over the row the dropdown just advanced past, so the swatch lands beside
            // the control rather than under the next row, then up one more pixel. It sits just
            // before the dropdown's left edge, since the dropdown ends at the panel's padding.
            int swatchX = body.controlX() - 6 - 20;
            int swatchY = body.y() - (SporeTheme.ROW_HEIGHT + 2) - 5;
            body.graphics().fill(swatchX, swatchY, swatchX + 20, swatchY + SporeTheme.CONTROL_H,
                    0xFFFFFFFF);
            body.graphics().fill(swatchX + 1, swatchY + 1, swatchX + 19,
                    swatchY + SporeTheme.CONTROL_H - 1,
                    PingPalette.argb(palette.get(selected)));
        }

        body.section(RelayLang.text("relay.config.section.ping_wheel"));
        body.toggle(RelayLang.text("relay.config.ping_wheel_enabled"), config.pingWheelEnabled,
                RelayLang.text("relay.config.ping_wheel_enabled.desc"), on -> {
                    config.pingWheelEnabled = on;
                    config.save();
                });
        boolean wheel = config.pingWheelEnabled;
        body.toggle(RelayLang.text("relay.config.ping_wheel_sneak_close"), config.pingWheelSneakClose,
                wheel, RelayLang.text("relay.config.ping_wheel_sneak_close.desc"), on -> {
                    config.pingWheelSneakClose = on;
                    config.save();
                });
        body.toggle(RelayLang.text("relay.config.ping_wheel_snapback"),
                config.pingWheelCentreSnapback, wheel,
                RelayLang.text("relay.config.ping_wheel_snapback.desc"), on -> {
                    config.pingWheelCentreSnapback = on;
                    config.save();
                });
        body.slider(RelayLang.text("relay.config.ping_wheel_snap"), config.pingWheelSnapDistance,
                TeamConfig.PING_WHEEL_SNAP_MIN, TeamConfig.PING_WHEEL_SNAP_MAX, "px",
                RelayLang.text("relay.config.ping_wheel_snap.desc"), wheel, value -> {
                    config.pingWheelSnapDistance = value;
                    config.save();
                });

        body.section(RelayLang.text("relay.config.section.escape_tunnel"));
        body.toggle(RelayLang.text("relay.config.tunnel_snapping"), config.escapeTunnelSnapping,
                RelayLang.text("relay.config.tunnel_snapping.desc"), on -> {
                    config.escapeTunnelSnapping = on;
                    config.save();
                });
        body.slider(RelayLang.text("relay.config.tunnel_snap_range"), config.escapeTunnelSnapRange,
                TeamConfig.ESCAPE_TUNNEL_SNAP_MIN, TeamConfig.ESCAPE_TUNNEL_SNAP_MAX, " blocks",
                RelayLang.text("relay.config.tunnel_snap_range.desc"), config.escapeTunnelSnapping,
                value -> {
                    config.escapeTunnelSnapRange = value;
                    config.save();
                });
        body.slider(RelayLang.text("relay.config.tunnel_clear_blocks"), config.escapeTunnelClearBlocks,
                5, 100, " blocks", RelayLang.text("relay.config.tunnel_clear_blocks.desc"), true,
                value -> {
                    // In fives: the slider picks any whole number along it.
                    config.escapeTunnelClearBlocks = Math.clamp(Math.round(value / 5.0f) * 5, 5, 100);
                    config.save();
                });
    }

    // ------------------------------------------------------------- Toasts

    private void drawToasts(Body body) {
        body.section(RelayLang.text("relay.config.section.general"));
        body.toggle(RelayLang.text("relay.config.custom_toasts"), config.customToasts,
                RelayLang.text("relay.config.custom_toasts.desc"), on -> {
                    config.customToasts = on;
                    config.save();
                    // One in the new style, so the switch shows what it changed.
                    RelayToasts.preview();
                });

        body.section(RelayLang.text("relay.config.section.shown_toasts"));
        for (RelayToasts.Kind kind : RelayToasts.Kind.values()) {
            body.toggle(RelayLang.text(kind.labelKey), RelayToasts.enabled(kind), null, on -> {
                RelayToasts.setEnabled(kind, on);
                config.save();
            });
        }
    }

    // ------------------------------------------------------------- General

    private void drawGeneral(Body body) {
        body.section(RelayLang.text("relay.config.section.sharing"));
        body.toggle(RelayLang.text("relay.config.share_location"), config.globalShareEnabled,
                RelayLang.text("relay.config.share_location.desc"), on -> {
                    config.globalShareEnabled = on;
                    config.save();
                    TeamLocatorClient.syncToServer();
                });
        body.toggle(RelayLang.text("relay.config.share_armor"), config.shareArmor,
                RelayLang.text("relay.config.share_armor.desc"), on -> {
                    config.shareArmor = on;
                    config.save();
                    TeamLocatorClient.syncToServer();
                });
        body.toggle(RelayLang.text("relay.config.share_health"), config.shareHealth,
                RelayLang.text("relay.config.share_health.desc"), on -> {
                    config.shareHealth = on;
                    config.save();
                    TeamLocatorClient.syncToServer();
                });

        body.section(RelayLang.text("relay.config.section.chat"));
        body.toggle(RelayLang.text("relay.config.chat_enabled"), config.chatEnabled,
                RelayLang.text("relay.config.chat_enabled.desc"), on -> {
                    config.chatEnabled = on;
                    config.save();
                });
        body.textBox(RelayLang.text("relay.config.chat_prefix"), chatPrefixInput, 60,
                RelayLang.text("relay.config.chat_prefix.desc"));

        drawMarkerSection(body);

        body.section(RelayLang.text("relay.config.section.path_finding"));
        pathFinding.setEnumEntries(TeamConfig.PathFindingMode.values(),
                value -> RelayLang.text(switch (value) {
                    case ALWAYS -> "relay.config.path_finding.always";
                    case KEYBIND -> "relay.config.path_finding.keybind";
                    default -> "relay.config.path_finding.underground";
                }).getString());
        body.dropdown(RelayLang.text("relay.config.path_finding"), pathFinding,
                config.pathFindingMode, null);
        pathPearls.setEnumEntries(TeamConfig.PathPearls.values(),
                value -> RelayLang.text(switch (value) {
                    case ON -> "relay.config.path_pearls.on";
                    case OFF -> "relay.config.path_pearls.off";
                    default -> "relay.config.path_pearls.auto";
                }).getString());
        body.dropdown(RelayLang.text("relay.config.path_pearls"), pathPearls, config.pathPearls,
                null);

    }

    /**
     * The in-world teammate markers. A section of the General page rather than
     * a tab of its own: five rows is not enough to justify one, and they sit
     * naturally under the sharing settings that decide whether there is
     * anything to mark.
     */
    private void drawMarkerSection(Body body) {
        body.section(RelayLang.text("relay.config.section.player_marker"));
        body.toggle(RelayLang.text("relay.config.player_markers_enabled"),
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
        Text note = xaeroDraws ? RelayLang.text("relay.config.player_marker_size.xaero") : null;

        body.slider(RelayLang.text("relay.config.player_marker_size"), config.playerMarkerSize,
                TeamConfig.MARKER_SIZE_MIN, TeamConfig.MARKER_SIZE_MAX, "px",
                note != null ? note : RelayLang.text("relay.config.player_marker_size.desc"),
                usable, value -> {
                    config.playerMarkerSize = value;
                    config.save();
                });
        body.slider(RelayLang.text("relay.config.player_marker_opacity"),
                config.playerMarkerIdleOpacity, TeamConfig.MARKER_OPACITY_MIN,
                TeamConfig.MARKER_OPACITY_MAX, "%",
                note != null ? note : RelayLang.text("relay.config.player_marker_opacity.desc"),
                usable, value -> {
                    config.playerMarkerIdleOpacity = value;
                    config.save();
                });
        body.slider(RelayLang.text("relay.config.player_marker_hide"),
                config.playerMarkerHideDistance, TeamConfig.MARKER_HIDE_MIN,
                TeamConfig.MARKER_HIDE_MAX, "m",
                note != null ? note : RelayLang.text("relay.config.player_marker_hide.desc"),
                usable, value -> {
                    config.playerMarkerHideDistance = value;
                    config.save();
                });
        body.toggle(RelayLang.text("relay.config.player_marker_show_distance"),
                config.playerMarkerShowDistance,
                RelayLang.text("relay.config.player_marker_show_distance.desc"), on -> {
                    config.playerMarkerShowDistance = on;
                    config.save();
                });
    }

    // ----------------------------------------------------------------- HUD

    private void drawHud(Body body) {
        body.section(RelayLang.text("relay.config.section.hud"));
        body.toggle(RelayLang.text("relay.config.hud_enabled"), config.hudEnabled,
                RelayLang.text("relay.config.hud_enabled.desc"), on -> {
                    config.hudEnabled = on;
                    config.save();
                });

        drawPositionRow(body);
        drawScaleRow(body);

        hudAlign.setEnumEntries(TeamConfig.HudAlign.values(),
                value -> hudAlignLabel(value).getString());
        body.dropdown(RelayLang.text("relay.config.hud_align"), hudAlign, config.hudAlign, null);

        body.toggle(RelayLang.text("relay.config.hud_grow_up"), config.hudGrowUp,
                RelayLang.text("relay.config.hud_grow_up.desc"), on -> {
                    config.hudGrowUp = on;
                    config.save();
                });
        body.toggle(RelayLang.text("relay.config.hud_show_coords"), config.hudShowCoords, null,
                on -> {
                    config.hudShowCoords = on;
                    config.save();
                });
        body.toggle(RelayLang.text("relay.config.hud_shorten_coords"), config.hudShortenCoords,
                RelayLang.text("relay.config.hud_shorten_coords.desc"), on -> {
                    config.hudShortenCoords = on;
                    config.save();
                });
        body.toggle(RelayLang.text("relay.config.hud_show_health"), config.hudShowHealth,
                RelayLang.text("relay.config.hud_show_health.desc"), on -> {
                    config.hudShowHealth = on;
                    config.save();
                });

        armorDisplay.setEnumEntries(TeamConfig.ArmorDisplay.values(),
                value -> armorDisplayLabel(value).getString());
        body.dropdown(RelayLang.text("relay.config.hud_show_armor"), armorDisplay,
                config.hudArmorDisplay, null);

        // Durability only means anything while armor is being shown at all.
        durabilityDisplay.setEnumEntries(TeamConfig.DurabilityDisplay.values(),
                value -> durabilityDisplayLabel(value).getString());
        // No reason text: the row's own description already says what this
        // depends on, and the original had none either.
        durabilityDisplay.setEnabled(config.hudArmorDisplay != TeamConfig.ArmorDisplay.OFF);
        body.dropdown(RelayLang.text("relay.config.hud_durability"), durabilityDisplay,
                config.hudDurabilityDisplay, RelayLang.text("relay.config.hud_durability.desc"));

        body.section(RelayLang.text("relay.config.section.hud_colors"));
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
        body.hoverControlRow();
        body.graphics().drawText(body.font(), RelayLang.text("relay.config.hud_position"),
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
                body.x() + body.font().getWidth(RelayLang.text("relay.config.hud_position")),
                body.controlLabelY() + 10, RelayLang.text("relay.config.hud_position.desc"));
        body.advance(SporeTheme.ROW_HEIGHT + 2);
    }

    /** HUD scale, which runs 0.5..2.0 rather than over a list of steps. */
    private void drawScaleRow(Body body) {
        body.hoverControlRow();
        body.graphics().drawText(body.font(), RelayLang.text("relay.config.hud_scale"),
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
        body.advance(SporeTheme.ROW_HEIGHT + 2);
    }

    /** A hex colour field with a live swatch beside it. */
    private void drawColorRow(Body body, String labelKey, SporeTextBox box, int argb) {
        body.textBox(RelayLang.text(labelKey), box, 70, RelayLang.text(labelKey + ".desc"));

        // Back up over the row the text box just advanced past, so the swatch
        // lands beside it rather than under the next one. The box ends at the
        // panel's padding, so the swatch sits on its left.
        int swatchX = body.controlX(70) - 8 - 20;
        int swatchY = body.y() - SporeTheme.ROW_HEIGHT - 2 - 4;
        // Rounded like the text box it sits beside. The colour takes the same
        // radius as the white edge around it, not one less: the pixel of inset
        // is already what makes that edge visible, and stepping the radius too
        // would cancel it exactly at the corners.
        SporeDraw.roundedFill(body.graphics(), swatchX, swatchY, swatchX + 20,
                swatchY + SporeTheme.CONTROL_H, SporeTheme.CONTROL_RADIUS, 0xFFFFFFFF);
        SporeDraw.roundedFill(body.graphics(), swatchX + 1, swatchY + 1, swatchX + 19,
                swatchY + SporeTheme.CONTROL_H - 1, SporeTheme.CONTROL_RADIUS, argb);
    }

    // -------------------------------------------------------- Integrations

    private void drawIntegrations(Body body) {
        boolean minimap = XaeroCompat.isMinimapInstalled();
        boolean worldMap = XaeroCompat.isWorldMapInstalled();

        body.section(RelayLang.text("relay.config.section.xaero"));

        // Each control is disabled when the mod that acts on it is absent, so
        // a setting that could not possibly do anything reads as unavailable
        // rather than broken. The two have different requirements: the
        // map-icon flag is honoured by both Xaero trackers, while the
        // in-world icon is enforced by a mixin into the minimap's renderer.
        body.toggle(RelayLang.text("relay.config.xaero_map_icons"), config.xaeroMapIcons,
                minimap || worldMap,
                minimap || worldMap ? null : RelayLang.text("relay.config.integration.missing"),
                on -> {
                    config.xaeroMapIcons = on;
                    config.save();
                });
        body.toggle(RelayLang.text("relay.config.xaero_markers"), config.useXaeroInWorldIcons,
                minimap,
                minimap ? RelayLang.text("relay.config.xaero_markers.desc")
                        : RelayLang.text("relay.config.integration.missing"),
                on -> {
                    config.useXaeroInWorldIcons = on;
                    config.save();
                });
    }

    // --------------------------------------------------------------- Trust

    private void drawTrust(Body body) {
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

        List<TrustEntry> entries = currentList();
        if (entries.isEmpty()) {
            body.label(RelayLang.text("relay.config.trust_empty"));
            return;
        }

        body.columnHeading(RelayLang.text("relay.config.column.alerts"), 0, 2);
        body.columnHeading(RelayLang.text("relay.config.column.visibility"), 1, 2);
        body.endHeadings();

        // The X's zone fires from mouseClicked, a separate pass from this one, so it records its
        // target and the removal happens here on the next draw -- also keeping it out of the
        // iteration below, which a live remove would break.
        if (pendingRemoval != null) {
            entries.remove(pendingRemoval);
            pendingRemoval = null;
            config.save();
            TeamLocatorClient.syncToServer();
            if (entries.isEmpty()) {
                body.label(RelayLang.text("relay.config.trust_empty"));
                return;
            }
        }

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

            drawFaceAndName(body, entry);
            body.advance(SporeTheme.ROW_HEIGHT);
        }
    }

    /**
     * The remove X at the right end of a trust row. Drawn by hand rather than with
     * {@link dev.spog.spore.ui.widget.SporeIconButton}: that is a real widget, so it would not
     * scroll with the row, and it paints a panel border this row does not want.
     *
     * <p>Clicking only records the entry in {@link #pendingRemoval}; the list is edited on the
     * next draw, since zones fire from {@code mouseClicked} rather than from this pass.
     */
    private void drawRemoveX(Body body, TrustEntry entry) {
        int cx = body.columnX(0, 2) - REMOVE_INSET;
        // The glyph's centre is half a pixel above cy, which puts it on the switches' centre
        // line: columnSwitch draws them at y - 2, twelve tall.
        int cy = body.y() + 4;
        // The glyph spans cx - ARM to cx + ARM + 2, so its middle is cx + 1.
        int left = cx + 1 - REMOVE_HALF;
        int top = cy - REMOVE_HALF;
        int size = REMOVE_HALF * 2;
        boolean hovered = SporeDraw.inside(body.mouseX(), body.mouseY(), left, top, size, size);

        // Faint until pointed at, so a row of them does not read as a column of warnings.
        int color = hovered ? REMOVE_COLOR_HOVER : REMOVE_COLOR;
        for (int r = -REMOVE_ARM; r <= REMOVE_ARM; r++) {
            // Each diagonal is two pixels wide on every row. Where the two meet in the middle
            // they cover the same pixels, and filling those twice with a translucent colour
            // draws them darker than the arms -- so overlapping runs are filled once.
            int a = cx + r;
            int b = cx - r;
            int lo = Math.min(a, b);
            int hi = Math.max(a, b);
            if (hi < lo + 2) {
                body.graphics().fill(lo, cy + r, hi + 2, cy + r + 1, color);
            } else {
                body.graphics().fill(lo, cy + r, lo + 2, cy + r + 1, color);
                body.graphics().fill(hi, cy + r, hi + 2, cy + r + 1, color);
            }
        }

        body.addZone(new dev.spog.spore.ui.screen.Zone(left, top, left + size, top + size,
                () -> pendingRemoval = entry, StandardCursors.POINTING_HAND));
    }

    /** The name field and the Add button beside it. */
    private void drawAddPlayerRow(Body body) {
        body.hoverControlRow();
        body.graphics().drawText(body.font(), RelayLang.text("relay.config.add_player"),
                body.x(), body.controlLabelY(), SporeTheme.LABEL_COLOR, true);

        // The box and the Add button end together at the panel's padding.
        int boxX = body.controlX(130 + 5 + 65);
        int top = body.y() - 4;
        nameInput.place(body.graphics(), boxX, top, 130, body.viewTop(), body.viewBottom(),
                nameInput.isFocused());
        body.addZone(new dev.spog.spore.ui.screen.Zone(boxX, top, boxX + 130,
                top + SporeTheme.CONTROL_H, () -> setFocused(nameInput.widget()),
                StandardCursors.IBEAM));

        // The Add button, drawn rather than a widget so it scrolls with the
        // row it belongs to.
        int buttonX = boxX + 135;
        boolean hovered = body.mouseX() >= buttonX && body.mouseX() < buttonX + 65
                && body.mouseY() >= top && body.mouseY() < top + SporeTheme.CONTROL_H;
        dev.spog.spore.ui.theme.SporeDraw.panel(body.graphics(), buttonX, top, buttonX + 65,
                top + SporeTheme.CONTROL_H,
                hovered ? SporeTheme.BUTTON_FILL_HOVER : SporeTheme.BUTTON_FILL,
                hovered ? SporeTheme.CONTROL_BORDER_ACTIVE : SporeTheme.CONTROL_BORDER);
        dev.spog.spore.ui.theme.SporeDraw.centered(body.graphics(), body.font(),
                RelayLang.text("relay.config.add"), buttonX, top, 65, SporeTheme.CONTROL_H,
                SporeTheme.BUTTON_TEXT);
        body.addZone(new dev.spog.spore.ui.screen.Zone(buttonX, top, buttonX + 65,
                top + SporeTheme.CONTROL_H, this::addTypedPlayer));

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

    /** A player's face and name, at the current row. */
    private void drawFaceAndName(Body body, TrustEntry entry) {
        UUID id = safeUuid(entry);
        SkinTextures skin;
        // A name is preferred from the tab list, which is current, over the
        // stored one, which was right when the entry was added.
        String name = entry.name != null ? entry.name
                : (id != null ? id.toString().substring(0, 8) : "?");
        if (id != null && MinecraftClient.getInstance().getNetworkHandler() != null) {
            PlayerListEntry info =
                    MinecraftClient.getInstance().getNetworkHandler().getPlayerListEntry(id);
            skin = Skins.of(MinecraftClient.getInstance(), id);
            if (info != null) {
                name = info.getProfile().name();
            }
        } else {
            skin = DefaultSkinHelper.getSteve();
        }
        // Centred on the switches' centre line, y + 3.5.
        PlayerSkinDrawer.draw(body.graphics(), skin, body.x(), body.y() - 3, 14);
        body.graphics().drawText(body.font(), Text.literal(name),
                body.x() + 20, body.y(), SporeTheme.TITLE_COLOR, false);
    }

    // ------------------------------------------------------------- helpers

    private List<TrustEntry> currentList() {
        TeamConfig.TrustList list = config.activeList();
        // A mutable list even when disconnected in SERVER mode, so add and
        // remove callbacks that slip past their guards cannot throw
        // UnsupportedOperationException.
        return list != null ? list.trusted : new java.util.ArrayList<>();
    }

    /** The five colours for the signed-in account, or empty if there is not one yet. */
    private static List<String> pingPalette() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.getSession() == null || mc.getSession().getUuidOrNull() == null) {
            return List.of();
        }
        return PingPalette.forPlayer(mc.getSession().getUuidOrNull());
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

    private Text hudAlignLabel(TeamConfig.HudAlign align) {
        String key = switch (align) {
            case CENTER -> "relay.config.hud_align.center";
            case RIGHT -> "relay.config.hud_align.right";
            case TABLE -> "relay.config.hud_align.table";
            default -> "relay.config.hud_align.left";
        };
        return RelayLang.text(key);
    }

    /**
     * On/Off reuse vanilla's own components rather than mod-local copies, so a
     * resource pack that restyles {@code options.on}/{@code options.off}
     * restyles these too. Only LOWEST, which vanilla has no word for, is ours.
     */
    private Text armorDisplayLabel(TeamConfig.ArmorDisplay display) {
        return switch (display) {
            case OFF -> ScreenTexts.OFF;
            case LOWEST -> RelayLang.text("relay.config.hud_show_armor.lowest");
            default -> ScreenTexts.ON;
        };
    }

    private Text durabilityDisplayLabel(TeamConfig.DurabilityDisplay display) {
        String key = switch (display) {
            case BAR -> "bar";
            case NUMBER_ONLY -> "number_only";
            case BOTH -> "both";
        };
        return RelayLang.text("relay.config.hud_durability." + key);
    }

    private Text modeLabel(TeamConfig.Mode mode) {
        return RelayLang.text(mode == TeamConfig.Mode.GLOBAL
                ? "relay.config.active_list.global" : "relay.config.active_list.server");
    }
}
