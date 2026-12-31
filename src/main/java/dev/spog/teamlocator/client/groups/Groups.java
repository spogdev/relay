package dev.spog.teamlocator.client.groups;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import dev.spog.teamlocator.TeamLocatorConstants;
import dev.spog.teamlocator.client.PingPalette;
import dev.spog.teamlocator.client.Mentions;
import dev.spog.teamlocator.client.RelayChatMessages;
import dev.spog.teamlocator.client.RelayLang;
import dev.spog.teamlocator.client.RelayToasts;
import dev.spog.teamlocator.client.TeamLocatorClient;
import dev.spog.teamlocator.client.config.TeamConfig;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The groups this player is in, their open invites, and who in each is online.
 *
 * <p>The groups themselves live on the relay. This keeps a copy, saved to
 * {@code config/relay-groups.json}, so the lists show straight away and the relay only sends what
 * changed: on connecting, the cached revisions go up in a {@code group-sync}, and only newer copies
 * come back. Every later change arrives as it happens. Who is online is never cached, as it is out
 * of date the moment it is written.
 *
 * <p>Frames arrive on the socket thread and are applied on the game thread, where the screens and
 * the trust sets read them, so nothing here needs locking beyond the maps being concurrent.
 */
@Environment(EnvType.CLIENT)
public final class Groups {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path PATH = FabricLoader.getInstance().getConfigDir()
            .resolve(TeamLocatorConstants.MOD_ID + "-groups.json");

    /**
     * One open invite: the group's id, name, server and owner, whether it shares coordinates, and
     * who is in it. The last two are null from a relay too old to send them.
     */
    public record Invite(String group, String name, String label, String server, String from, String fromId,
                         Boolean sharing, List<Group.Member> members) {
        public Invite(String group, String name, String label, String server, String from, String fromId) {
            this(group, name, label, server, from, fromId, null, null);
        }

        /** Whether the group shares coordinates; taken to when the relay doesn't say. */
        public boolean shares() {
            return sharing == null || sharing;
        }

        /** The owner's UUID, or null from a relay too old to send it. */
        public UUID fromUuid() {
            try {
                return fromId != null ? UUID.fromString(fromId) : null;
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }

    /**
     * One chat message in a group: its place in the group's history (-1 for one sent from here,
     * until the history is loaded again), who sent it, by UUID and name, and when.
     */
    public record ChatLine(long seq, UUID from, String name, String text, long at, String kind, String color) {
        /** A message, rather than a line the relay wrote about someone being invited, joining or leaving. */
        public boolean message() {
            return kind == null;
        }

        /** The player's ping colour as ARGB: theirs when the relay knew it, else their first. */
        public int argb() {
            return PingPalette.argb(color != null ? color : from != null ? PingPalette.forPlayer(from, 0) : null);
        }
    }

    /** How many messages each group's chat keeps here; older ones drop off the top. */
    private static final int CHAT_KEPT = 1000;
    /** Groups whose history has older lines on the relay than are loaded here. */
    private static final Set<String> chatMore = ConcurrentHashMap.newKeySet();
    /** Groups with a history request out. */
    private static final Set<String> chatLoading = ConcurrentHashMap.newKeySet();

    private static final Map<String, Group> groups = new ConcurrentHashMap<>();
    /** Each group's chat since the game started. Not saved: the relay doesn't store it either. */
    private static final Map<String, List<ChatLine>> chats = new ConcurrentHashMap<>();
    private static volatile List<Invite> invites = List.of();
    private static final Map<String, Set<UUID>> online = new ConcurrentHashMap<>();

    static {
        load();
    }

    private Groups() {
    }

    // ---- reading ----

    /** Every group this player is in, by name. */
    public static List<Group> all() {
        List<Group> list = new ArrayList<>(groups.values());
        list.sort(Comparator.comparing((Group g) -> g.name == null ? "" : g.name,
                String.CASE_INSENSITIVE_ORDER));
        return list;
    }

    /** The groups belonging to the server this player is on, or none at the menu. */
    public static List<Group> here() {
        String scope = TeamConfig.currentRelayScope();
        if (scope == null) {
            return List.of();
        }
        List<Group> list = new ArrayList<>();
        for (Group g : all()) {
            if (scope.equals(g.server)) {
                list.add(g);
            }
        }
        return list;
    }

    /** Whether {@code g} is a group on the server this player is on. */
    public static boolean isHere(Group g) {
        return isHere(g.server);
    }

    /** Whether {@code server}, a relay scope, is the one this player is on. */
    public static boolean isHere(String server) {
        String scope = TeamConfig.currentRelayScope();
        // Every singleplayer world goes by one name, so a group there is not this world's.
        if (scope == null || scope.equals("singleplayer")) {
            return false;
        }
        if (scope.equals(server)) {
            return true;
        }
        // Some networks hand out a different IP per connection; the address typed stays the same.
        Map<String, String> typed = TeamLocatorClient.CONFIG.serverAddresses;
        String mine = typed.get(scope);
        return mine != null && mine.equalsIgnoreCase(typed.get(server));
    }

    /** Whether {@code player} owns one of this player's groups on the server they are on. */
    public static boolean ownsOneHere(UUID player) {
        String scope = TeamConfig.currentRelayScope();
        if (scope == null) {
            return false;
        }
        for (Group g : groups.values()) {
            if (scope.equals(g.server) && g.ownedBy(player)) {
                return true;
            }
        }
        return false;
    }

    /** Every group, by server: each server's heading to its groups, servers by heading. */
    public static Map<String, List<Group>> byServer() {
        Map<String, List<Group>> out = new LinkedHashMap<>();
        List<Group> list = all();
        list.sort(Comparator.comparing(Group::serverHeading, String.CASE_INSENSITIVE_ORDER));
        for (Group g : list) {
            out.computeIfAbsent(g.server, k -> new ArrayList<>()).add(g);
        }
        return out;
    }

    public static Group get(String id) {
        return groups.get(id);
    }

    public static List<Invite> invites() {
        // A blocked player's invite is not shown, but not turned down either: unblocking brings it back.
        TeamConfig config = TeamLocatorClient.CONFIG;
        return invites.stream().filter(i -> !config.isBlocked(i.fromUuid())).toList();
    }

    /**
     * The members of {@code group} on its server right now. This player counts whenever they are
     * on that server, without waiting for the relay to say so.
     */
    public static Set<UUID> online(String group) {
        Set<UUID> told = online.getOrDefault(group, Set.of());
        Group g = groups.get(group);
        UUID self = self();
        if (g == null || self == null || told.contains(self) || !g.server.equals(TeamConfig.currentRelayScope())) {
            return told;
        }
        Set<UUID> withSelf = new HashSet<>(told);
        withSelf.add(self);
        return withSelf;
    }

    /** The messages in {@code group}'s chat this session, oldest first. */
    public static List<ChatLine> chat(String group) {
        List<ChatLine> lines = chats.get(group);
        return lines == null ? List.of() : List.copyOf(lines);
    }

    /** Whether the relay has older lines of the group's chat than are loaded. */
    public static boolean chatHasMore(String group) {
        return chatMore.contains(group);
    }

    public static boolean chatLoading(String group) {
        return chatLoading.contains(group);
    }

    /**
     * Asks the relay for the group's history: the newest page, which replaces what is here, or
     * with {@code older} the page before the oldest line loaded. One request at a time per group.
     */
    public static void requestHistory(Group g, boolean older) {
        if (!TeamLocatorClient.RELAY.isReady() || !chatLoading.add(g.id)) {
            return;
        }
        Long before = null;
        if (older) {
            for (ChatLine line : chat(g.id)) {
                if (line.seq() > 0) {
                    before = line.seq();
                    break;
                }
            }
            if (before == null) {
                chatLoading.remove(g.id);
                return;
            }
        }
        if (before != null) {
            send("group-history", "group", g.id, "before", before);
        } else {
            send("group-history", "group", g.id);
        }
    }

    public static UUID self() {
        var user = MinecraftClient.getInstance().getSession();
        return user != null ? user.getUuidOrNull() : null;
    }

    // ---- requests ----

    /** A new group on the server this player is on, named after its server-list entry. */
    public static void create(String name) {
        var data = MinecraftClient.getInstance().getCurrentServerEntry();
        String label = data != null ? (data.name != null && !data.name.isBlank() ? data.name : data.address) : "";
        send("group-create", "name", name, "label", label);
    }

    public static void rename(Group g, String name) {
        send("group-rename", "group", g.id, "name", name);
    }

    public static void setSharing(Group g, boolean on) {
        send("group-settings", "group", g.id, "sharing", on);
    }

    public static void setInvites(Group g, boolean on) {
        send("group-settings", "group", g.id, "invites", on);
    }

    public static void invite(Group g, UUID player, String name) {
        send("group-invite", "group", g.id, "player", player.toString(), "name", name);
    }

    public static void uninvite(Group g, UUID player) {
        send("group-uninvite", "group", g.id, "player", player.toString());
    }

    public static void answer(Invite invite, boolean accept) {
        send("group-answer", "group", invite.group(), "accept", accept);
        // Gone from the list now, rather than when the relay's new one comes back.
        List<Invite> rest = new ArrayList<>(invites);
        rest.removeIf(i -> i.group().equals(invite.group()));
        invites = List.copyOf(rest);
    }

    /**
     * Declines every open invite this player's settings turn away: all of them when they take
     * invites from no one, and those to a group on a server they have never joined when they take
     * them only from players on servers they share. Declined rather than hidden, so the inviter
     * sees the answer instead of an invite left open.
     */
    public static void declineUnwanted() {
        TeamConfig config = TeamLocatorClient.CONFIG;
        if (config.invitesFrom == TeamConfig.InvitesFrom.EVERYONE || !TeamLocatorClient.RELAY.isReady()) {
            return;
        }
        for (Invite i : List.copyOf(invites)) {
            if (!wanted(config, i)) {
                answer(i, false);
            }
        }
    }

    private static boolean wanted(TeamConfig config, Invite i) {
        return switch (config.invitesFrom) {
            case EVERYONE -> true;
            case NO_ONE -> false;
            // A server they have joined, or one a group of theirs is on.
            case MUTUAL_SERVERS -> i.server() != null && (config.knownServers.contains(i.server())
                    || i.server().equals(TeamConfig.currentRelayScope())
                    || groups.values().stream().anyMatch(g -> i.server().equals(g.server)));
        };
    }

    public static void kick(Group g, UUID player) {
        send("group-kick", "group", g.id, "player", player.toString());
    }

    public static void setAdmin(Group g, UUID player, boolean on) {
        send("group-admin", "group", g.id, "player", player.toString(), "admin", on);
    }

    public static void transfer(Group g, UUID player) {
        send("group-transfer", "group", g.id, "player", player.toString());
    }

    public static void leave(Group g) {
        send("group-leave", "group", g.id);
    }

    /**
     * Says {@code text} to the rest of {@code g}. It goes into the group's chat here at once, and
     * becomes the group the chat prefix sends to when that follows the last one written to.
     *
     * @return false if the relay isn't connected, so nothing was sent
     */
    public static boolean sendChat(Group g, String text) {
        if (!TeamLocatorClient.RELAY.isReady()) {
            return false;
        }
        UUID self = self();
        String color = self != null ? PingPalette.forPlayer(self, TeamLocatorClient.CONFIG.pingColorIndex) : null;
        // Echoed back rather than added here, so it shows with the colour and place in the
        // history the relay gave it -- an admin's colour, say -- and reads the same on reopening.
        send("group-chat", "group", g.id, "text", text, "color", color, "echo", true);
        TeamConfig config = TeamLocatorClient.CONFIG;
        TeamConfig.used(config.recentGroupsSent, g.id);
        config.save();
        return true;
    }

    private static void addChat(Group g, ChatLine line) {
        List<ChatLine> lines = chats.computeIfAbsent(g.id, k -> new ArrayList<>());
        lines.add(line);
        if (lines.size() > CHAT_KEPT) {
            lines.subList(0, lines.size() - CHAT_KEPT).clear();
        }
        TeamConfig config = TeamLocatorClient.CONFIG;
        if (muted(g, line.from()) || line.message() && config.isBlocked(line.from())) {
            return;
        }
        boolean mention = line.message() && !line.from().equals(self()) && Mentions.mentionsMe(line.text());
        boolean reading = dev.spog.teamlocator.client.gui.RelayMenuScreen.showingChat(g.id);
        // Not into the game's chat as well while the player is reading the group's own.
        // Only the groups of the server being played on reach its chat.
        boolean forward = !reading && isHere(g) && switch (config.chatForwarding) {
            case ENABLED -> true;
            case DISABLED -> false;
            case MENTIONS_ONLY -> mention;
        };
        if (forward) {
            String who = config.displayName(String.valueOf(line.from()), line.name());
            if (line.message()) {
                RelayChatMessages.showGroup(g, who, line.text());
            } else {
                RelayChatMessages.showGroupEvent(g.name, who, systemText(line.kind()));
            }
        }
        if (mention && (forward || reading)) {
            Mentions.ping();
        }
    }

    /** What a line the relay wrote says after the player's name: "joined the group" and so on. */
    public static String systemText(String kind) {
        return RelayLang.text("relay.groups.system." + kind).getString();
    }

    /**
     * How a group's server is shown: the address this player has it under in their server list,
     * rather than the numeric {@code ip:port} the relay knows it by, where one can be matched.
     *
     * <p>Matched by the address they joined it with, remembered on each join; failing that, by
     * resolving every server-list entry the way joining does -- SRV record, then every address the
     * host has, since networks often hand out several -- in the background, every few minutes.
     * Until a match turns up, the numeric address, without the default port.
     */
    public static String address(String scope) {
        if (scope == null) {
            return "";
        }
        String typed = TeamLocatorClient.CONFIG.serverAddresses.get(scope);
        if (typed != null && !typed.isBlank()) {
            return typed;
        }
        refreshResolved();
        typed = resolved.get(scope);
        if (typed != null) {
            return typed;
        }
        return scope.endsWith(":25565") ? scope.substring(0, scope.length() - ":25565".length()) : scope;
    }

    /** Each server-list entry's resolved {@code ip:port}s, to the address as typed. */
    private static volatile Map<String, String> resolved = Map.of();
    private static volatile long resolvedAt;
    private static volatile boolean resolving;
    private static final long RESOLVE_EVERY_MILLIS = 5 * 60 * 1000;

    private static void refreshResolved() {
        long now = System.currentTimeMillis();
        if (resolving || now - resolvedAt < RESOLVE_EVERY_MILLIS) {
            return;
        }
        resolving = true;
        resolvedAt = now;
        List<String> typed = new ArrayList<>();
        try {
            var list = new net.minecraft.client.option.ServerList(MinecraftClient.getInstance());
            list.loadFile();
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).address != null && !list.get(i).address.isBlank()) {
                    typed.add(list.get(i).address.trim());
                }
            }
        } catch (RuntimeException e) {
            TeamLocatorConstants.LOGGER.debug("Could not read the server list", e);
        }
        // DNS blocks, so off the render thread.
        Thread t = new Thread(() -> {
            Map<String, String> out = new ConcurrentHashMap<>();
            for (String ip : typed) {
                try {
                    var address = net.minecraft.client.network.ServerAddress.parse(ip);
                    var r = net.minecraft.client.network.AllowedAddressResolver.DEFAULT
                            .resolve(address);
                    if (r.isEmpty()) {
                        continue;
                    }
                    int port = r.get().getPort();
                    out.putIfAbsent(r.get().getHostAddress().toLowerCase(java.util.Locale.ROOT) + ":" + port, ip);
                    for (java.net.InetAddress a : java.net.InetAddress.getAllByName(r.get().getHostName())) {
                        out.putIfAbsent(a.getHostAddress().toLowerCase(java.util.Locale.ROOT) + ":" + port, ip);
                    }
                } catch (Exception e) {
                    TeamLocatorConstants.LOGGER.debug("Could not resolve {}", ip, e);
                }
            }
            resolved = Map.copyOf(out);
            resolving = false;
        }, "relay-server-names");
        t.setDaemon(true);
        t.start();
    }

    /** Whether this player has muted the group, or the member within it. */
    private static boolean muted(Group g, UUID member) {
        TeamConfig.GroupPrefs prefs = TeamLocatorClient.CONFIG.groupPrefs.get(g.id);
        return (prefs != null && prefs.muted)
                || TeamLocatorClient.CONFIG.memberMuted(g, String.valueOf(member));
    }

    /** The cached revisions, sent once the relay has let us in. */
    public static void sync() {
        JsonObject known = new JsonObject();
        groups.forEach((id, g) -> known.addProperty(id, g.rev));
        JsonObject o = new JsonObject();
        o.addProperty("type", "group-sync");
        UUID self = self();
        if (self != null) {
            // So lines about us are in our colour even when we are at the menu, sending no positions.
            o.addProperty("color", PingPalette.forPlayer(self, TeamLocatorClient.CONFIG.pingColorIndex));
        }
        o.add("known", known);
        TeamLocatorClient.RELAY.sendRaw(o);
    }

    private static String lastRequest;

    /** The type of the last request made of the relay, connected or not; for the client gametest. */
    public static String lastRequestForTest() {
        return lastRequest;
    }

    private static void send(String type, Object... kv) {
        lastRequest = type;
        JsonObject o = new JsonObject();
        o.addProperty("type", type);
        for (int i = 0; i < kv.length; i += 2) {
            Object v = kv[i + 1];
            if (v instanceof Boolean b) {
                o.addProperty((String) kv[i], b);
            } else if (v instanceof Number n) {
                o.addProperty((String) kv[i], n);
            } else {
                o.addProperty((String) kv[i], String.valueOf(v));
            }
        }
        if (!TeamLocatorClient.RELAY.isReady()) {
            return;
        }
        TeamLocatorClient.RELAY.sendRaw(o);
    }

    // ---- frames from the relay, on the socket thread ----

    /** Takes a {@code group-*} frame; true if it was one. */
    public static boolean handle(String type, JsonObject obj) {
        switch (type) {
            case "group-state" -> {
                Group g = GSON.fromJson(obj.get("group"), Group.class);
                onGame(() -> {
                    groups.put(g.id, g);
                    changed();
                });
            }
            case "group-removed" -> {
                String id = obj.get("group").getAsString();
                onGame(() -> {
                    Group gone = groups.remove(id);
                    online.remove(id);
                    chats.remove(id);
                    TeamLocatorClient.CONFIG.forgetGroup(id, gone == null ? null : gone.server);
                    TeamLocatorClient.CONFIG.save();
                    changed();
                });
            }
            case "group-invites" -> {
                List<Invite> list = GSON.fromJson(obj.get("invites"),
                        new TypeToken<List<Invite>>() { }.getType());
                onGame(() -> {
                    Set<String> before = new HashSet<>();
                    for (Invite i : invites) {
                        before.add(i.group());
                    }
                    invites = list == null ? List.of() : List.copyOf(list);
                    declineUnwanted();
                    for (Invite i : invites) {
                        if (!before.contains(i.group()) && !TeamLocatorClient.CONFIG.isBlocked(i.fromUuid())) {
                            RelayToasts.groupInvite(i.from(), i.name());
                        }
                    }
                });
            }
            case "group-presence" -> {
                String id = obj.get("group").getAsString();
                Set<UUID> set = new HashSet<>();
                for (var el : obj.getAsJsonArray("online")) {
                    set.add(UUID.fromString(el.getAsString()));
                }
                onGame(() -> online.put(id, Set.copyOf(set)));
            }
            case "group-chat" -> {
                String id = obj.get("group").getAsString();
                ChatLine line = line(obj);
                onGame(() -> {
                    Group g = groups.get(id);
                    if (g == null) {
                        return;
                    }
                    addChat(g, line);
                    if (line.from() != null && (line.from().equals(self())
                            || TeamLocatorClient.CONFIG.isBlocked(line.from()))) {
                        return; // our own, echoed back, or from someone we don't hear
                    }
                    TeamConfig.used(TeamLocatorClient.CONFIG.recentGroupsReceived, id);
                    TeamLocatorClient.CONFIG.save();
                });
            }
            case "group-history" -> {
                String id = obj.get("group").getAsString();
                boolean older = obj.has("before") && !obj.get("before").isJsonNull();
                boolean more = obj.has("more") && obj.get("more").getAsBoolean();
                List<ChatLine> lines = new ArrayList<>();
                for (var el : obj.getAsJsonArray("lines")) {
                    lines.add(line(el.getAsJsonObject()));
                }
                onGame(() -> {
                    chatLoading.remove(id);
                    if (!groups.containsKey(id)) {
                        return;
                    }
                    List<ChatLine> list = chats.computeIfAbsent(id, k -> new ArrayList<>());
                    if (older) {
                        list.addAll(0, lines);
                    } else {
                        list.clear();
                        list.addAll(lines);
                    }
                    if (more) {
                        chatMore.add(id);
                    } else {
                        chatMore.remove(id);
                    }
                });
            }
            // The relay's refusals are not shown: the menu has no line at the top for them.
            case "group-error" -> {
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    /** A line of chat from a {@code group-chat} frame or a {@code group-history} page. */
    private static ChatLine line(JsonObject o) {
        return new ChatLine(o.has("seq") ? o.get("seq").getAsLong() : -1,
                UUID.fromString(o.get("from").getAsString()), o.get("name").getAsString(),
                o.has("text") ? o.get("text").getAsString() : "",
                o.has("at") ? o.get("at").getAsLong() : System.currentTimeMillis(),
                o.has("kind") && !o.get("kind").isJsonNull() ? o.get("kind").getAsString() : null,
                o.has("color") && !o.get("color").isJsonNull() ? o.get("color").getAsString() : null);
    }

    private static void onGame(Runnable r) {
        MinecraftClient.getInstance().execute(r);
    }

    /** Members or settings moved: the trust sets change with them, and the cache is rewritten. */
    private static void changed() {
        TeamLocatorClient.syncToServer();
        save();
    }

    // ---- cache ----

    private static void load() {
        try {
            if (Files.exists(PATH)) {
                List<Group> list = GSON.fromJson(Files.readString(PATH, StandardCharsets.UTF_8),
                        new TypeToken<List<Group>>() { }.getType());
                if (list != null) {
                    for (Group g : list) {
                        if (g != null && g.id != null) {
                            groups.put(g.id, g);
                        }
                    }
                }
            }
        } catch (Exception e) {
            TeamLocatorConstants.LOGGER.warn("Could not read the group cache; the relay will resend it", e);
        }
    }

    private static void save() {
        try {
            Files.createDirectories(PATH.getParent());
            Files.writeString(PATH, GSON.toJson(new ArrayList<>(groups.values())), StandardCharsets.UTF_8);
        } catch (Exception e) {
            TeamLocatorConstants.LOGGER.warn("Could not save the group cache", e);
        }
    }

    /** For tests: replace the cache. */
    public static void putForTest(Group g, Set<UUID> onlineNow) {
        groups.put(g.id, g);
        online.put(g.id, onlineNow);
    }

    /** For tests: an invite as if the relay had sent it. */
    public static void inviteForTest(Invite invite) {
        List<Invite> list = new ArrayList<>(invites);
        list.add(invite);
        invites = List.copyOf(list);
    }

    /** For tests: a chat message as if the relay had sent it. */
    public static void chatForTest(Group g, UUID from, String name, String text) {
        eventForTest(g, from, name, text, null);
    }

    /** For tests: a chat message arriving from the relay, forwarded and pinged as a real one is. */
    public static void receiveForTest(Group g, UUID from, String name, String text) {
        addChat(g, new ChatLine(-1, from, name, text, System.currentTimeMillis(), null, null));
    }

    /** For tests: a line the relay wrote, of this kind, about {@code from}. */
    public static void eventForTest(Group g, UUID from, String name, String text, String kind) {
        chats.computeIfAbsent(g.id, k -> new ArrayList<>())
                .add(new ChatLine(chats.getOrDefault(g.id, List.of()).size() + 1, from, name, text,
                        System.currentTimeMillis(), kind, null));
    }

    /** For tests: forget everything. */
    public static void clearForTest() {
        groups.clear();
        chats.clear();
        chatMore.clear();
        chatLoading.clear();
        online.clear();
        invites = List.of();
    }
}
