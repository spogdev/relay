package dev.spog.teamlocator.client.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.spog.teamlocator.TeamLocatorConstants;
import dev.spog.teamlocator.client.RelaySettings;
import dev.spog.teamlocator.client.trust.TrustConfig;
import dev.spog.spore.ui.widget.SporeSlider;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ServerInfo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Client-side persistent config: the global and per-server trust lists, active-list selection,
 * share toggle, and HUD position. Serialized to {@code config/relay.json} via Gson. All mutation
 * goes through this instance; call {@link #save()} after changes.
 */
public class TeamConfig extends TrustConfig {
    /**
     * Horizontal alignment of each HUD row (head + text as a unit) within the widest row.
     * {@link #TABLE} is different in kind: instead of shifting whole rows, it lays the coordinate
     * fields out in right-aligned columns from a shared origin, so the X/Y/Z of every row line up
     * and all rows end at the same x — a spreadsheet-style layout.
     */
    public enum HudAlign { LEFT, CENTER, RIGHT, TABLE }

    /**
     * How much of a teammate's armor the HUD shows. {@code LOWEST} keeps only the piece closest to
     * breaking — the one worth knowing about mid-fight — for a HUD that stays narrow.
     */
    public enum ArmorDisplay { OFF, ALL, LOWEST }

    /**
     * How a piece's remaining durability is shown.
     *
     * <p>{@link #BAR} is vanilla's inventory bar under the icon. {@link #NUMBER_ONLY} trades that for
     * a figure, which is precise where the bar is only approximate — at a glance a bar cannot tell
     * you whether a chestplate has 40 hits left or 4. {@link #BOTH} keeps the bar on the icon and
     * adds the figure beside it, for players who want the at-a-glance colour and the exact count.
     */
    public enum DurabilityDisplay { BAR, NUMBER_ONLY, BOTH }

    /**
     * When routes to teammates are drawn without holding the Show Paths key, which always shows them.
     * {@link #UNDERGROUND} is while you or the teammate are under a roof: the tunnels the routes are
     * for, and not open ground where the marker is enough. {@link #KEYBIND} is never: only while the
     * key is held.
     */
    public enum PathFindingMode { UNDERGROUND, ALWAYS, KEYBIND }

    /**
     * Whether routes may pearl through gaps: {@link #AUTO} only while you carry an ender pearl,
     * since a route you cannot follow is no help.
     */
    public enum PathPearls { AUTO, ON, OFF }

    // ---- persisted fields (Gson) ----
    public boolean globalShareEnabled = true;
    /**
     * Share our equipped armor and its durability with trusted players. On by default — it only
     * ever reaches players already trusted with our position (the relay gates armor behind the
     * position-sharing set), so the default matches what a team installing the mod expects to just
     * work. Independent of {@link #globalShareEnabled}.
     */
    public boolean shareArmor = true;
    /**
     * Share our current health with trusted players. On by default, matching armor: it only reaches
     * players already trusted with our position (the relay gates it behind the position-sharing
     * set), so a team installing the mod gets it working without hunting for a switch. Turning it
     * off stops it being sent at all, rather than merely hiding it locally.
     */
    public boolean shareHealth = true;
    /**
     * Which of the five UUID-derived ping colours this player uses, 0-4. The palette itself is not
     * stored: it is derived from the account's UUID on demand, so it cannot drift out of sync with
     * what the relay independently computes when validating a ping.
     */
    public int pingColorIndex = 0;
    /** The {@code #rrggbb} a supporter has picked, used while {@link #pingColorIndex} points at it. */
    public String pingCustomColor = "#ffffff";

    /** {@code value} as lowercase {@code #rrggbb}, or null if it is not one. */
    public static String normalizeColor(String value) {
        return value != null && value.matches("#[0-9a-fA-F]{6}") ? value.toLowerCase(java.util.Locale.ROOT) : null;
    }
    /**
     * How long a location ping stays on screen, in seconds. A viewer-side setting: it governs how
     * long <em>this</em> player sees pings, both teammates' and their own, so two people can watch
     * the same ping for different lengths of time. Runs 5s..600s in 5s steps, or
     * {@link SporeSlider#INFINITE} for pings that stay until replaced or the player disconnects.
     */
    public int pingDisplaySeconds = 30;
    /** Show teammates' location pings at all. */
    public boolean showPings = true;
    /**
     * Draw pings through terrain. On by default because a callout you cannot see is not a callout —
     * the whole point is pointing at something behind a hill. Turning it off makes pings occlude
     * like ordinary geometry, for players who find them visually noisy.
     */
    public boolean pingsThroughWalls = true;
    /**
     * Whether an arriving ping plays a sound.
     *
     * <p>On by default because a ping placed behind you is invisible until something draws your
     * attention to it.
     */
    public boolean mapPingSound = true;

    /**
     * Whether relay chat works at all. Gates both directions: with this off nothing is sent when you
     * type the prefix (the message goes to the Minecraft server as ordinary chat instead) and
     * incoming relay messages are not shown.
     */
    public boolean chatEnabled = true;
    /**
     * Typing this character at the start of a message routes it to trusted players over the relay
     * instead of the Minecraft server. A single character, so it is quick to type and unlikely to
     * collide with normal speech at the start of a line.
     */
    public String chatPrefix = "#";

    /** Which group the chat prefix sends to. */
    public enum DefaultGroupChat { LAST_SENT, LAST_RECEIVED }

    /**
     * Which group a message typed with {@link #chatPrefix} goes to: the one last written to in the
     * Groups menu, or the one last heard from. With no such group it goes to trusted players over
     * plain relay chat, as before groups.
     */
    public DefaultGroupChat defaultGroupChat = DefaultGroupChat.LAST_SENT;
    /** Which group messages are also shown in MinecraftClient chat, not only in the Groups menu. */
    public enum ChatForwarding { ENABLED, DISABLED, MENTIONS_ONLY }

    public ChatForwarding chatForwarding = ChatForwarding.ENABLED;
    /** The on/off setting {@link #chatForwarding} replaced, read once from an older config and then dropped. */
    public Boolean groupChatForwarding;
    /**
     * Group ids in the order last written to, and last heard from, newest last: what
     * {@link #defaultGroupChat} picks from.
     */
    public java.util.List<String> recentGroupsSent = new java.util.ArrayList<>();
    public java.util.List<String> recentGroupsReceived = new java.util.ArrayList<>();

    /** Moves {@code group} to the newest end of {@code recent}. */
    public static void used(java.util.List<String> recent, String group) {
        recent.remove(group);
        recent.add(group);
    }

    /**
     * The id of the group {@link #defaultGroupChat} picks just now among those of the server being
     * played on, or null before there is one.
     */
    public String defaultGroupId() {
        var recent = defaultGroupChat == DefaultGroupChat.LAST_RECEIVED ? recentGroupsReceived : recentGroupsSent;
        for (int i = recent.size() - 1; i >= 0; i--) {
            var group = dev.spog.teamlocator.client.groups.Groups.get(recent.get(i));
            if (group != null && dev.spog.teamlocator.client.groups.Groups.isHere(group)) {
                return group.id;
            }
        }
        return null;
    }

    /** Who may invite this player to a group; anyone else's invites are declined as they come. */
    public enum InvitesFrom { EVERYONE, MUTUAL_SERVERS, NO_ONE }

    public InvitesFrom invitesFrom = InvitesFrom.EVERYONE;
    /**
     * Every server this player has joined, by relay scope: the "mutual servers" an invite's group
     * must be on when {@link #invitesFrom} asks for one.
     */
    public Set<String> knownServers = new HashSet<>();
    /** For each server joined, by relay scope, the address it was joined by, as typed in the server list. */
    public java.util.Map<String, String> serverAddresses = new java.util.HashMap<>();

    /** Notes a server joined, for {@link #knownServers} and {@link #serverAddresses}. */
    public void rememberServer(String scope, String typed) {
        if (scope == null || "singleplayer".equals(scope)) {
            return;
        }
        boolean changed = knownServers.add(scope);
        if (typed != null && !typed.isBlank() && !typed.trim().equals(serverAddresses.get(scope))) {
            serverAddresses.put(scope, typed.trim());
            changed = true;
        }
        if (changed) {
            save();
        }
    }

    /** Where the multiplayer screen's Groups button goes. */
    public enum ButtonCorner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

    /** Whether the multiplayer screen has a Groups button at all. */
    public boolean groupsButton = true;
    public ButtonCorner groupsButtonPosition = ButtonCorner.BOTTOM_RIGHT;
    /**
     * Minimum gap between pings accepted from any <em>one</em> player, in seconds; 0 is no limit.
     * Per-sender rather than global, so one teammate spamming pings cannot stop everyone else's from
     * showing. Purely a local viewing preference — it filters what this client draws and never
     * affects what other players see.
     */
    public int mapPingCooldownSeconds = 0;
    /**
     * How far the mouse must move, in screen pixels, for the ping wheel to select the ping type it
     * is moving towards. Lower is quicker to flick; higher is harder to pick by accident.
     */
    public int pingWheelSnapDistance = 40;
    /**
     * Whether holding Ping opens the ping wheel. Off, a press places a plain ping where the player
     * is looking, as before the wheel.
     */
    public boolean pingWheelEnabled = false;
    /** Whether sneaking while the ping wheel is open closes it without pinging. */
    public boolean pingWheelSneakClose = true;
    /** Whether bringing the mouse back near the middle of the wheel selects the centre again. */
    public boolean pingWheelCentreSnapback = true;
    /**
     * Whether an escape tunnel placed near a 1x1 shaft going straight down at least
     * {@link #escapeTunnelClearBlocks} deep moves onto the block above the shaft.
     */
    public boolean escapeTunnelSnapping = false;
    /**
     * How far, in blocks, someone has to fall near a teammate's escape tunnel to use it up; also how
     * deep a shaft has to be for tunnel snapping. 5 to 100, in steps of 5.
     */
    public int escapeTunnelClearBlocks = 20;
    /**
     * How close, in blocks, an escape tunnel has to be aimed to a shaft's nearest block for tunnel
     * snapping to move it there.
     */
    public int escapeTunnelSnapRange = 5;

    /** Smallest and largest {@link #escapeTunnelSnapRange} the slider offers. */
    public static final int ESCAPE_TUNNEL_SNAP_MIN = 1;
    public static final int ESCAPE_TUNNEL_SNAP_MAX = 16;

    /** Smallest and largest {@link #pingWheelSnapDistance} the slider offers. */
    public static final int PING_WHEEL_SNAP_MIN = 5;
    public static final int PING_WHEEL_SNAP_MAX = 200;

    /** The steps the Blocks to Clear slider offers: 5 to 100 in fives. */
    public static final int[] ESCAPE_TUNNEL_CLEAR_STEPS = java.util.stream.IntStream
            .rangeClosed(1, 20).map(i -> i * 5).toArray();

    /**
     * How long this player sees a ping, in milliseconds. Infinite is {@link Long#MAX_VALUE}, since a
     * ping goes once it is older than this; the -1 setting passed through as it is would expire
     * every ping at once.
     */
    public long pingLifetimeMillis() {
        return pingDisplaySeconds == SporeSlider.INFINITE ? Long.MAX_VALUE : pingDisplaySeconds * 1000L;
    }

    /**
     * The relay every client connects to. Fixed rather than a setting: there is one relay, and a
     * client pointed anywhere else only cuts itself off from its team. A {@code relayUrl} left in
     * an older config file is ignored.
     */
    public static final String RELAY_URL = "wss://relay.spog.dev";
    /** HUD anchor as a fraction of screen size so it survives resolution / GUI-scale changes. */
    public double hudX = 0.01;
    public double hudY = 0.30;
    /** HUD size multiplier (0.5–2.0). */
    public double hudScale = 1.0;
    /**
     * When true the list grows bottom-to-top: the anchor becomes the block's bottom edge and rows
     * stack upward from it (row 1 closest to the anchor), so adding teammates expands the list
     * upward instead of downward.
     */
    public boolean hudGrowUp = false;
    /** How each HUD row is aligned within the widest row. */
    public HudAlign hudAlign = HudAlign.LEFT;
    /** Show each teammate's coordinates (and dimension) on the HUD row. */
    public boolean hudShowCoords = true;
    /**
     * How much of each teammate's armor the HUD row shows. Only ever displays what a teammate
     * chooses to share ({@link #shareArmor}) — this is our own view of it.
     *
     * <p>Named apart from the old boolean {@code hudShowArmor} on purpose: Gson cannot read
     * {@code true} into an enum, and a type clash on one field aborts the whole parse and resets
     * every other setting. {@link #sanitize()} migrates the old value instead.
     */
    public ArmorDisplay hudArmorDisplay = ArmorDisplay.ALL;
    /**
     * The pre-enum boolean, read only to migrate a config written before {@link #hudArmorDisplay}
     * existed. Boxed so a missing field stays null rather than defaulting to false and reading as
     * a deliberate "off". Never written back: {@link #sanitize()} clears it once carried over.
     */
    @Deprecated
    private Boolean hudShowArmor;
    /** HUD text colors as "#RRGGBB": primary = names & punctuation, secondary = numbers & dimension. */
    public String hudPrimaryColor = "#FFFFFF";
    public String hudSecondaryColor = "#AAAAAA";
    /**
     * Show each teammate's health on their HUD row. Their client must be new enough to report it;
     * an older one shows nothing rather than a wrong number.
     */
    public boolean hudShowHealth = true;
    /** How durability is drawn for each armor piece the HUD shows. */
    public DurabilityDisplay hudDurabilityDisplay = DurabilityDisplay.BAR;
    /** Master HUD visibility, flipped by the toggle-HUD keybind. */
    public boolean hudEnabled = true;
    /**
     * Abbreviate large HUD coordinates: {@code 3723, 50, 4282} becomes {@code 3.7k, 50, 4.3k}. Off by
     * default because the exact figure is what you read out to a teammate; this is for players who
     * care more about a compact row than the last three digits.
     */
    public boolean hudShortenCoords = false;

    /** Whether teammates' in-world location markers are drawn at all, by either renderer. */
    public boolean playerMarkersEnabled = true;
    /**
     * Size of the mod's own in-world marker, as the width of the player face in screen pixels. The
     * frame adds a pixel on every side, and the hover name scales with this. Only affects the mod's
     * renderer — Xaero's markers are sized by Xaero's own settings.
     */
    public int playerMarkerSize = 5;
    /** Bounds for {@link #playerMarkerSize}, shared with the config slider. */
    public static final int MARKER_SIZE_MIN = 2;
    public static final int MARKER_SIZE_MAX = 24;

    /**
     * How opaque an in-world marker is while the crosshair is not on it, as a percentage. Looking at
     * a marker always shows it at full opacity; this is only its resting state, so a screen full of
     * teammates can be made as quiet or as prominent as the player likes.
     */
    public int playerMarkerIdleOpacity = 63;
    public static final int MARKER_OPACITY_MIN = 10;
    public static final int MARKER_OPACITY_MAX = 100;

    /**
     * How close a teammate must be, in blocks, for their marker to disappear. Inside this range you
     * can see the player themselves, so the marker is redundant; it fades in over the following few
     * blocks rather than popping.
     */
    public int playerMarkerHideDistance = 10;
    public static final int MARKER_HIDE_MIN = 0;
    public static final int MARKER_HIDE_MAX = 64;

    /**
     * How far away a teammate may be before their marker is hidden, in thousands of blocks. 0 sets
     * no limit.
     */
    public int playerMarkerMaxThousands = 0;
    public static final int MARKER_MAX_THOUSANDS = 100;
    /** What the slider offers, left to right: each thousand to 10, each five to 100, then no limit. */
    public static final int[] MARKER_MAX_STEPS = java.util.stream.IntStream.concat(
            java.util.stream.IntStream.concat(
                    java.util.stream.IntStream.rangeClosed(1, 10),
                    java.util.stream.IntStream.iterate(15, k -> k <= MARKER_MAX_THOUSANDS, k -> k + 5)),
            java.util.stream.IntStream.of(0)).toArray();

    /**
     * Show how far away a teammate is, in blocks, beside their marker while it is hovered. On by
     * default: the marker already tells you the direction, and the distance is what turns that into
     * a decision about whether to go to them.
     */
    public boolean playerMarkerShowDistance = true;

    /**
     * Draw the mod's toasts in the Spore style rather than as vanilla's system toasts. Either way
     * they slide in at the top right with the game's own.
     */
    public boolean customToasts = true;
    /** Each of the mod's toasts, which can be switched off one by one; see {@code RelayToasts}. */
    public boolean toastConnectionLost = true;
    public boolean toastConnectionRestored = true;
    public boolean toastBanned = true;
    public boolean toastUpdateAvailable = true;
    public boolean toastGroupInvite = true;

    /**
     * When routes to teammates are drawn; see {@link PathFindingMode}. Keybind Only by default:
     * routes are kept ready either way, and a line across the screen is something to ask for rather
     * than something that appears.
     */
    public PathFindingMode pathFindingMode = PathFindingMode.KEYBIND;
    /** Whether routes may pearl through gaps; see {@link PathPearls}. */
    public PathPearls pathPearls = PathPearls.AUTO;
    /** Show relay teammates on Xaero's Minimap / World Map (when those mods are installed). */
    public boolean xaeroMapIcons = true;
    /**
     * Draw teammates' floating in-world icons with Xaero's own renderer instead of the mod's
     * built-in one. Only has any effect when Xaero's Minimap is installed (its in-world icon comes
     * from a mixin into the minimap's renderer); with Xaero absent the mod always draws its own.
     *
     * <p>Default false: the built-in icon is the standard, so the feature works with no other mod
     * installed. Turn this on only to prefer Xaero's look where Xaero is present. Exactly one of the
     * two ever draws — see {@code TeammateIconRenderer} and {@code PlayerTrackerMinimapElementRendererMixin}.
     */
    public boolean useXaeroInWorldIcons = false;
    /** What the relay last said about the settings screen, or null if it has said nothing. */
    public volatile RelaySettings relaySettings;

    /**
     * This player's own settings for each group they are in, by group id: whether the whole group
     * is muted, and which members are muted or not shared with. Theirs alone -- the relay never
     * sees these, and the other members cannot change them.
     */
    public static class GroupPrefs {
        public boolean muted;
        public Set<String> mutedMembers = new HashSet<>();
        public Set<String> hiddenMembers = new HashSet<>();
    }

    public java.util.Map<String, GroupPrefs> groupPrefs = new java.util.HashMap<>();
    /**
     * What was set on members in groups since left, by the group's server, so that a synced mute
     * or hiding outlasts the group it was set in. Counts only as far as syncing reaches.
     */
    public java.util.Map<String, GroupPrefs> leftGroupPrefs = new java.util.HashMap<>();

    /** Drops a group this player is no longer in, keeping what was set on its members. */
    public void forgetGroup(String id, String server) {
        GroupPrefs was = groupPrefs.remove(id);
        if (was == null || isEmpty(was.mutedMembers) && isEmpty(was.hiddenMembers)) {
            return;
        }
        GroupPrefs left = leftGroupPrefs.computeIfAbsent(server == null ? "" : server, k -> new GroupPrefs());
        if (was.mutedMembers != null) {
            left.mutedMembers.addAll(was.mutedMembers);
        }
        if (was.hiddenMembers != null) {
            left.hiddenMembers.addAll(was.hiddenMembers);
        }
    }

    private static boolean isEmpty(Set<String> set) {
        return set == null || set.isEmpty();
    }

    /**
     * How far muting a member, or not sharing with them, reaches beyond the group whose page the
     * switch was flipped on: nowhere, the other groups on that group's server, or every group.
     */
    public enum PermissionSync { DISABLED, GROUPS, GLOBAL }

    public PermissionSync permissionSync = PermissionSync.DISABLED;

    /** Players whose messages are hidden from relay chat, by UUID, with the name they were added by. */
    public java.util.Map<String, String> blocked = new java.util.LinkedHashMap<>();
    /** Set by "Don't show this again" on the question asked before joining a group while sharing. */
    public boolean shareWarningDismissed;

    public boolean isBlocked(UUID player) {
        return player != null && blocked.containsKey(player.toString());
    }

    public void block(UUID player, String name) {
        blocked.put(player.toString(), name);
    }

    public void unblock(UUID player) {
        blocked.remove(player.toString());
    }

    /**
     * The groups whose switches for a member count in {@code group}: its own, and under
     * {@link #permissionSync} those of the other groups in {@code all} it reaches.
     */
    private List<String> syncedWith(dev.spog.teamlocator.client.groups.Group group,
                                    java.util.Collection<dev.spog.teamlocator.client.groups.Group> all) {
        List<String> ids = new java.util.ArrayList<>();
        ids.add(group.id);
        if (permissionSync != PermissionSync.DISABLED) {
            for (var other : all) {
                if (!other.id.equals(group.id) && (permissionSync == PermissionSync.GLOBAL
                        || java.util.Objects.equals(other.server, group.server))) {
                    ids.add(other.id);
                }
            }
        }
        return ids;
    }

    /** The settings that count in {@code group}: those of the groups synced with it, and of ones left. */
    private List<GroupPrefs> reached(dev.spog.teamlocator.client.groups.Group group,
                                     java.util.Collection<dev.spog.teamlocator.client.groups.Group> all) {
        List<GroupPrefs> list = new java.util.ArrayList<>();
        for (String id : syncedWith(group, all)) {
            list.add(groupPrefs.get(id));
        }
        if (permissionSync == PermissionSync.GLOBAL) {
            list.addAll(leftGroupPrefs.values());
        } else if (permissionSync == PermissionSync.GROUPS) {
            list.add(leftGroupPrefs.get(group.server));
        }
        list.removeIf(java.util.Objects::isNull);
        return list;
    }

    /**
     * Whether {@code member} is muted (or, with {@code hidden}, not shared with) in {@code group}:
     * by its own switch, or that of any group synced with it. Any one is enough, so turning
     * syncing on never unmutes anyone or starts sharing with someone.
     */
    boolean restricted(dev.spog.teamlocator.client.groups.Group group, String member, boolean hidden,
                       java.util.Collection<dev.spog.teamlocator.client.groups.Group> all) {
        for (GroupPrefs p : reached(group, all)) {
            Set<String> set = hidden ? p.hiddenMembers : p.mutedMembers;
            if (set != null && set.contains(member)) {
                return true;
            }
        }
        return false;
    }

    /** Flips what {@link #restricted} answers, everywhere {@code group}'s switch reaches. */
    void toggle(dev.spog.teamlocator.client.groups.Group group, String member, boolean hidden,
                java.util.Collection<dev.spog.teamlocator.client.groups.Group> all) {
        if (!restricted(group, member, hidden, all)) {
            for (String id : syncedWith(group, all)) {
                GroupPrefs p = prefs(id);
                (hidden ? p.hiddenMembers : p.mutedMembers).add(member);
            }
            return;
        }
        for (GroupPrefs p : reached(group, all)) {
            Set<String> set = hidden ? p.hiddenMembers : p.mutedMembers;
            if (set != null) {
                set.remove(member);
            }
        }
    }

    public boolean memberMuted(dev.spog.teamlocator.client.groups.Group group, String member) {
        return restricted(group, member, false, dev.spog.teamlocator.client.groups.Groups.all());
    }

    public boolean memberHidden(dev.spog.teamlocator.client.groups.Group group, String member) {
        return restricted(group, member, true, dev.spog.teamlocator.client.groups.Groups.all());
    }

    public void toggleMemberMuted(dev.spog.teamlocator.client.groups.Group group, String member) {
        toggle(group, member, false, dev.spog.teamlocator.client.groups.Groups.all());
    }

    public void toggleMemberHidden(dev.spog.teamlocator.client.groups.Group group, String member) {
        toggle(group, member, true, dev.spog.teamlocator.client.groups.Groups.all());
    }

    /** This player's settings for a group, made on first use. */
    public GroupPrefs prefs(String group) {
        GroupPrefs p = groupPrefs.computeIfAbsent(group, k -> new GroupPrefs());
        if (p.mutedMembers == null) {
            p.mutedMembers = new HashSet<>();
        }
        if (p.hiddenMembers == null) {
            p.hiddenMembers = new HashSet<>();
        }
        return p;
    }

    /**
     * What this player calls other players, by UUID, in place of their account name in the group
     * cards. Theirs alone, like {@link #groupPrefs}: no one else sees them.
     */
    public java.util.Map<String, String> nicknames = new java.util.HashMap<>();

    /** The nickname given to {@code player}, or their own name if they have none. */
    public String displayName(String player, String name) {
        String nick = player != null ? nicknames.get(player) : null;
        return nick != null && !nick.isBlank() ? nick : name;
    }

    // ---- persistence ----
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    /** Where the config is saved; looked up when needed, so the unit tests can parse one without Fabric running. */
    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve(TeamLocatorConstants.MOD_ID + ".json");
    }

    public static TeamConfig load() {
        try {
            if (Files.exists(path())) {
                TeamConfig cfg = parse(Files.readString(path(), StandardCharsets.UTF_8));
                if (cfg != null) {
                    return cfg;
                }
            }
        } catch (Exception e) {
            TeamLocatorConstants.LOGGER.error("Failed to load TeamLocator config, using defaults", e);
            // Kept beside the new one rather than written over, so the settings and trust lists in it
            // can still be recovered by hand.
            try {
                Files.copy(path(), path().resolveSibling(path().getFileName() + ".broken"),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException copy) {
                TeamLocatorConstants.LOGGER.error("Could not keep the unreadable config", copy);
            }
        }
        TeamConfig cfg = new TeamConfig();
        cfg.save();
        return cfg;
    }

    /** A config from its saved JSON, older versions' included, repaired; null for an empty file. */
    static TeamConfig parse(String json) {
        TeamConfig cfg = GSON.fromJson(json, TeamConfig.class);
        if (cfg != null) {
            cfg.sanitize();
        }
        return cfg;
    }

    /** What {@link #resetSettings} leaves alone: the trust lists, and which one is in use. */
    private static final java.util.Set<String> KEPT_ON_RESET =
            java.util.Set.of("relaySettings", "groupPrefs", "leftGroupPrefs", "nicknames", "blocked",
                    "recentGroupsSent", "recentGroupsReceived", "knownServers",
                    "serverAddresses");

    /**
     * Every setting back to its default, keeping the trust lists. Copies each saved field from a
     * fresh config, so a setting added later is reset with no change here. The caller saves.
     */
    public void resetSettings() {
        TeamConfig defaults = new TeamConfig();
        for (java.lang.reflect.Field field : TeamConfig.class.getDeclaredFields()) {
            int modifiers = field.getModifiers();
            if (java.lang.reflect.Modifier.isStatic(modifiers)
                    || java.lang.reflect.Modifier.isTransient(modifiers)
                    || KEPT_ON_RESET.contains(field.getName())) {
                continue;
            }
            try {
                field.setAccessible(true);
                field.set(this, field.get(defaults));
            } catch (IllegalAccessException e) {
                TeamLocatorConstants.LOGGER.warn("Could not reset {}", field.getName(), e);
            }
        }
    }

    public void save() {
        try {
            Files.createDirectories(path().getParent());
            Files.writeString(path(), GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (IOException e) {
            TeamLocatorConstants.LOGGER.error("Failed to save TeamLocator config", e);
        }
    }

    /** Repair nulls that a partial/older JSON file may leave after deserialization. */
    private void sanitize() {
        sanitizeTrust();
        if (permissionSync == null) permissionSync = PermissionSync.DISABLED;
        if (blocked == null) blocked = new java.util.LinkedHashMap<>();
        if (relaySettings != null) relaySettings.clean();
        if (groupPrefs == null) groupPrefs = new java.util.HashMap<>();
        if (leftGroupPrefs == null) leftGroupPrefs = new java.util.HashMap<>();
        if (recentGroupsSent == null) recentGroupsSent = new java.util.ArrayList<>();
        if (recentGroupsReceived == null) recentGroupsReceived = new java.util.ArrayList<>();
        if (nicknames == null) nicknames = new java.util.HashMap<>();
        if (pathFindingMode == null) pathFindingMode = PathFindingMode.KEYBIND;
        if (pathPearls == null) pathPearls = PathPearls.AUTO;
        if (defaultGroupChat == null) defaultGroupChat = DefaultGroupChat.LAST_SENT;
        if (invitesFrom == null) invitesFrom = InvitesFrom.EVERYONE;
        if (groupChatForwarding != null) {
            chatForwarding = groupChatForwarding ? ChatForwarding.ENABLED : ChatForwarding.DISABLED;
            groupChatForwarding = null;
        }
        if (chatForwarding == null) chatForwarding = ChatForwarding.ENABLED;
        if (knownServers == null) knownServers = new HashSet<>();
        if (serverAddresses == null) serverAddresses = new java.util.HashMap<>();
        if (groupsButtonPosition == null) groupsButtonPosition = ButtonCorner.BOTTOM_RIGHT;
        if (hudScale < 0.5 || hudScale > 2.0) hudScale = 1.0;
        if (hudAlign == null) hudAlign = HudAlign.LEFT;
        // Carry the pre-enum boolean over once, then drop it so it never overrides the enum again.
        if (hudShowArmor != null) {
            hudArmorDisplay = hudShowArmor ? ArmorDisplay.ALL : ArmorDisplay.OFF;
            hudShowArmor = null;
        }
        if (hudArmorDisplay == null) hudArmorDisplay = ArmorDisplay.ALL;
        // Also catches a config written when OVER_ICON still existed: Gson leaves an unknown enum
        // constant null rather than failing, so without this the HUD would NPE on the first frame
        // for anyone who had selected it.
        if (hudDurabilityDisplay == null) hudDurabilityDisplay = DurabilityDisplay.BAR;
        if (!isValidHex(hudPrimaryColor)) hudPrimaryColor = "#FFFFFF";
        if (!isValidHex(hudSecondaryColor)) hudSecondaryColor = "#AAAAAA";
        if (pingColorIndex < 0 || pingColorIndex > 5) pingColorIndex = 0;
        if (pingCustomColor == null) pingCustomColor = "#ffffff";
        // Clamp rather than reset: a hand-edited size outside the slider's range is still an
        // expressed preference for "small" or "large", so honour the nearest legal value.
        if (playerMarkerSize < MARKER_SIZE_MIN) playerMarkerSize = MARKER_SIZE_MIN;
        if (playerMarkerSize > MARKER_SIZE_MAX) playerMarkerSize = MARKER_SIZE_MAX;
        playerMarkerIdleOpacity =
                Math.clamp(playerMarkerIdleOpacity, MARKER_OPACITY_MIN, MARKER_OPACITY_MAX);
        playerMarkerHideDistance =
                Math.clamp(playerMarkerHideDistance, MARKER_HIDE_MIN, MARKER_HIDE_MAX);
        playerMarkerMaxThousands = Math.clamp(playerMarkerMaxThousands, 0, MARKER_MAX_THOUSANDS);
        // -1 (Infinite) is a valid setting, so only reject values outside the range that are not it.
        if (pingDisplaySeconds != SporeSlider.INFINITE
                && (pingDisplaySeconds < 1 || pingDisplaySeconds > 600)) {
            pingDisplaySeconds = 30;
        }
        // 0 means "no cooldown" and is the default, so the floor here is 0 rather than 1.
        if (mapPingCooldownSeconds < 0 || mapPingCooldownSeconds > 600) mapPingCooldownSeconds = 0;
        if (pingWheelSnapDistance < PING_WHEEL_SNAP_MIN || pingWheelSnapDistance > PING_WHEEL_SNAP_MAX) {
            pingWheelSnapDistance = 40;
        }
        if (escapeTunnelClearBlocks < 5 || escapeTunnelClearBlocks > 100
                || escapeTunnelClearBlocks % 5 != 0) {
            escapeTunnelClearBlocks = 20;
        }
        if (escapeTunnelSnapRange < ESCAPE_TUNNEL_SNAP_MIN || escapeTunnelSnapRange > ESCAPE_TUNNEL_SNAP_MAX) {
            escapeTunnelSnapRange = 5;
        }
        // A blank or multi-character prefix would either swallow every message or never match, so
        // fall back rather than leave the user unable to chat normally. Whitespace is rejected for
        // the same reason: a space prefix would capture ordinary sentences.
        if (chatPrefix == null || chatPrefix.length() != 1
                || Character.isWhitespace(chatPrefix.charAt(0))) {
            chatPrefix = "#";
        }
    }

    // ---- server-address keying ----

    /**
     * The key this client saves the current server's trust list and active-list choice under, or
     * {@code null} at the menu. Singleplayer/LAN maps to {@code "singleplayer"}.
     *
     * <p>Keyed on the address the player typed, normalized, not on the IP it resolved to. The IP is
     * right for the relay's routing scope (see {@link #currentRelayScope()}) but wrong for storage:
     * many networks hand out a different IP from a pool on every connection -- one address showed up
     * as ninety-odd keys in a single config -- so a list saved under the IP was lost on the next
     * session. What the player typed is the one thing that stays the same between their sessions.
     * Falls back to the resolved peer when there is no typed address to use.
     */
    public static String currentServerKey() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.isInSingleplayer()) {
            return "singleplayer";
        }
        String typed = typedServerKey(mc);
        return typed != null ? typed : resolvedServerKey(mc);
    }

    /**
     * The scope the relay files this client under, or {@code null} at the menu. Singleplayer/LAN
     * maps to {@code "singleplayer"}.
     *
     * <p>Keyed on the live connection's <em>resolved</em> peer -- the IP and port the client is
     * actually talking to -- as {@code ip:port}, rather than on the address the user typed. Two
     * players on one server must produce the same key or the relay files them under different
     * scopes and they never see each other, and the typed address does not guarantee that: one can
     * use the hostname while the other uses the IP, and both are correct. The socket is the same
     * for everyone on the server whatever route they took to it, so it is the only honest identity
     * available client-side.
     *
     * <p>The port stays in the key: shared hosts (Folium and friends) put unrelated servers on one
     * box, distinguished only by port, and dropping it would merge strangers into one scope.
     */
    public static String currentRelayScope() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.isInSingleplayer()) {
            return "singleplayer";
        }
        String resolved = resolvedServerKey(mc);
        // No live connection yet (called between joining and the channel coming up): fall back to
        // the typed address so a scope exists at all.
        return resolved != null ? resolved : typedServerKey(mc);
    }

    /** The typed server address, trimmed and lowercased, with a default {@code :25565} dropped. */
    private static String typedServerKey(MinecraftClient mc) {
        ServerInfo data = mc.getCurrentServerEntry();
        if (data == null || data.address == null || data.address.isBlank()) {
            return null;
        }
        String ip = data.address.trim().toLowerCase(Locale.ROOT);
        if (ip.endsWith(":25565")) {
            ip = ip.substring(0, ip.length() - ":25565".length());
        }
        return ip;
    }

    /**
     * {@code ip:port} of the live connection's peer, or null if there is no resolved TCP peer to
     * read (no connection, or a non-IP transport such as a LAN/test channel).
     */
    private static String resolvedServerKey(MinecraftClient mc) {
        if (mc.getNetworkHandler() == null) {
            return null;
        }
        java.net.SocketAddress remote = mc.getNetworkHandler().getConnection().getAddress();
        if (!(remote instanceof java.net.InetSocketAddress inet) || inet.getAddress() == null) {
            return null;
        }
        // getHostAddress(), never getHostString()/toString(): those hand back the hostname the
        // client happened to dial, which is the very thing that differs between two players.
        return inet.getAddress().getHostAddress().toLowerCase(Locale.ROOT) + ":" + inet.getPort();
    }

    /**
     * Called on join, and on disconnect: switches the trust list to the joined server's.
     *
     * @return true if the active list's mode changed, meaning callers should re-push trust
     */
    public boolean onScopeChanged() {
        Mode previous = activeMode;
        onTrustScope(currentServerKey(), resolvedServerKey(MinecraftClient.getInstance()));
        save();
        return activeMode != previous;
    }

    @Override
    protected String serverKey() {
        return currentServerKey();
    }

    @Override
    public boolean trustListEnabled() {
        RelaySettings relay = relaySettings;
        return relay == null || relay.trustList;
    }

    // ---- HUD color helpers ----

    /** True for a "#RRGGBB" hex string. */
    public static boolean isValidHex(String s) {
        return s != null && s.matches("#[0-9a-fA-F]{6}");
    }

    public int hudPrimaryArgb() {
        return parseHex(hudPrimaryColor, 0xFFFFFFFF);
    }

    public int hudSecondaryArgb() {
        return parseHex(hudSecondaryColor, 0xFFAAAAAA);
    }

    private static int parseHex(String s, int fallback) {
        return isValidHex(s) ? 0xFF000000 | Integer.parseInt(s.substring(1), 16) : fallback;
    }

    // ---- derived sets used by networking ----

    /**
     * The effective outbound trust set uploaded to the server: the trust list's and the groups'
     * members that are shared with, or an empty set when sharing is disabled.
     */
    public Set<UUID> effectiveSharingSet() {
        Set<UUID> out = new HashSet<>();
        if (!globalShareEnabled) {
            return out;
        }
        addTrustSharing(out);
        // Group members the trust list has no entry for: their groups decide.
        inheritedHere().forEach((id, how) -> {
            if (how.sharing()) {
                out.add(id);
            }
        });
        return out;
    }

    /**
     * How the groups on this server treat one member the trust list has no entry for: the first
     * of those groups, for showing where they came from; whether they are muted, which takes
     * every group they share with us muting them; and whether we share with them, which takes any
     * one of those groups doing so.
     */
    public record Inherited(dev.spog.teamlocator.client.groups.Group group, String name,
                            boolean muted, boolean sharing) {
    }

    /**
     * Every member of a group on this server, other than this player, who has no entry in the
     * selected trust list -- an entry there decides for them instead -- with how their groups
     * treat them. Empty at the menu.
     */
    public java.util.Map<UUID, Inherited> inheritedHere() {
        java.util.Map<UUID, Inherited> out = new java.util.LinkedHashMap<>();
        UUID self = dev.spog.teamlocator.client.groups.Groups.self();
        for (var g : dev.spog.teamlocator.client.groups.Groups.here()) {
            GroupPrefs prefs = prefs(g.id);
            for (var m : g.members) {
                UUID id;
                try {
                    id = m.uuid();
                } catch (RuntimeException e) {
                    continue;
                }
                if (id.equals(self) || trustEntry(id) != null) {
                    continue;
                }
                boolean muted = prefs.muted || memberMuted(g, m.id);
                boolean sharing = g.sharing && !memberHidden(g, m.id);
                Inherited before = out.get(id);
                out.put(id, before == null ? new Inherited(g, m.name, muted, sharing)
                        : new Inherited(before.group(), before.name(), before.muted() && muted,
                                before.sharing() || sharing));
            }
        }
        return out;
    }

    /**
     * The mutual-trust set uploaded to the relay (sent as {@code alertsWith}, its name from when it
     * carried help alerts): everyone on the global list plus the active list, hidden entries
     * included ({@code hidden} withholds coordinates, not this), and independent of the share
     * toggle. Map pings and relay chat need it both ways round.
     */
    public Set<UUID> alertTrustSet() {
        Set<UUID> out = new HashSet<>();
        addTrustAlerts(out);
        // Everyone in a group on this server trusts everyone else in it, both ways.
        UUID self = dev.spog.teamlocator.client.groups.Groups.self();
        for (var g : dev.spog.teamlocator.client.groups.Groups.here()) {
            for (var m : g.members) {
                try {
                    UUID id = m.uuid();
                    if (!id.equals(self)) {
                        out.add(id);
                    }
                } catch (RuntimeException ignored) {
                    // not a uuid; skip
                }
            }
        }
        return out;
    }

    /**
     * Players muted here: hidden from the HUD, markers, routes and maps, and their pings, chat and
     * waypoints dropped. Only the selected list's mutes count, as only its sharing settings do -- a
     * mute in the global list does not follow you onto a server whose own list is selected, or
     * the other way round. The global list stands in when there is no server list to select, at
     * the menu.
     */
    public Set<UUID> mutedPingSet() {
        Set<UUID> out = new HashSet<>();
        addTrustMutes(out);
        // A muted group mutes its members, but not one the trust list has an entry for.
        inheritedHere().forEach((id, how) -> {
            if (how.muted()) {
                out.add(id);
            }
        });
        return out;
    }

    /**
     * Best-effort display name for a player, from the cached name on any trust-list entry (global
     * first, then every per-server list), then from any group of ours they are in. Used for
     * cross-server ping toasts, where the sender is not in our tab list. Null if we know no name.
     */
    public String nameFor(UUID id) {
        String trusted = trustName(id);
        if (trusted != null) {
            return trusted;
        }
        for (dev.spog.teamlocator.client.groups.Group g : dev.spog.teamlocator.client.groups.Groups.all()) {
            for (dev.spog.teamlocator.client.groups.Group.Member m : g.members) {
                if (id.toString().equals(m.id) && m.name != null && !m.name.isBlank()) {
                    return m.name;
                }
            }
        }
        return null;
    }

    /**
     * Updates the name saved for this player on every trust list they are on. The caller saves.
     *
     * @return whether any name changed
     */
    public boolean rename(UUID id, String name) {
        return renameTrusted(id, name);
    }
}
