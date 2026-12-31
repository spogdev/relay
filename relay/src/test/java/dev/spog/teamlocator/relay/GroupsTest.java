package dev.spog.teamlocator.relay;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import dev.spog.teamlocator.relay.auth.Verifier;
import dev.spog.teamlocator.relay.protocol.Messages;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Groups over real sockets: who hears what, who may do what, and that they survive a restart. */
class GroupsTest {
    private static final Gson GSON = new Gson();
    private static final String SERVER = "1.2.3.4:25565";

    @TempDir
    Path dir;

    private RelayServer server;
    private final List<Client> clients = new ArrayList<>();

    private static UUID uuidOf(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes());
    }

    private void start() throws Exception {
        server = new RelayServer(new InetSocketAddress("127.0.0.1", 0), new Verifier() {
            @Override
            public String newChallenge() {
                return "nonce";
            }

            @Override
            public UUID verify(String profileName, String serverId, InetAddress ip) {
                return uuidOf(profileName);
            }
        });
        server.storeGroupsIn(dir.resolve("groups.bin"));
        server.start();
        for (int i = 0; i < 100 && server.getPort() <= 0; i++) {
            Thread.sleep(20);
        }
    }

    private void stop() throws Exception {
        for (Client c : clients) {
            c.closeBlocking();
        }
        clients.clear();
        server.stop(500);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (server != null) {
            stop();
        }
    }

    private final class Client extends WebSocketClient {
        final String name;
        final int version;
        final String scope;
        final CountDownLatch authed = new CountDownLatch(1);
        final List<JsonObject> got = new CopyOnWriteArrayList<>();

        Client(String name, String scope, int version) throws Exception {
            super(new URI("ws://127.0.0.1:" + server.getPort()));
            this.name = name;
            this.scope = scope;
            this.version = version;
        }

        @Override
        public void onOpen(ServerHandshake h) {
            JsonObject o = new JsonObject();
            o.addProperty("type", "hello");
            o.addProperty("protocolVersion", version);
            o.addProperty("mcServer", scope);
            o.addProperty("profileName", name);
            send(GSON.toJson(o));
        }

        @Override
        public void onMessage(String message) {
            JsonObject o = GSON.fromJson(message, JsonObject.class);
            String type = o.get("type").getAsString();
            if (type.equals("auth-challenge")) {
                send("{\"type\":\"auth-response\"}");
            } else if (type.equals("auth-ok")) {
                got.add(o);
                authed.countDown();
            } else {
                got.add(o);
            }
        }

        @Override
        public void onClose(int code, String reason, boolean remote) {
        }

        @Override
        public void onError(Exception ex) {
        }

        void send(String type, Object... kv) {
            JsonObject o = new JsonObject();
            o.addProperty("type", type);
            for (int i = 0; i < kv.length; i += 2) {
                Object v = kv[i + 1];
                if (v instanceof Boolean b) {
                    o.addProperty((String) kv[i], b);
                } else if (v instanceof JsonObject j) {
                    o.add((String) kv[i], j);
                } else {
                    o.addProperty((String) kv[i], String.valueOf(v));
                }
            }
            send(GSON.toJson(o));
        }

        /** Waits for a frame of this type that passes {@code test}, newest first. */
        JsonObject await(String type, Predicate<JsonObject> test) throws InterruptedException {
            for (int i = 0; i < 250; i++) {
                for (int j = got.size() - 1; j >= 0; j--) {
                    JsonObject o = got.get(j);
                    if (o.get("type").getAsString().equals(type) && test.test(o)) {
                        return o;
                    }
                }
                Thread.sleep(20);
            }
            return null;
        }

        JsonObject latestGroup() throws InterruptedException {
            return await("group-state", o -> true).getAsJsonObject("group");
        }

        boolean saw(String type) {
            return got.stream().anyMatch(o -> o.get("type").getAsString().startsWith(type));
        }
    }

    private Client connect(String name) throws Exception {
        return connect(name, SERVER, Messages.PROTOCOL_VERSION);
    }

    private Client connect(String name, String scope, int version) throws Exception {
        Client c = new Client(name, scope, version);
        clients.add(c);
        assertTrue(c.connectBlocking(5, TimeUnit.SECONDS));
        assertTrue(c.authed.await(5, TimeUnit.SECONDS));
        if (version >= Messages.GROUPS_VERSION) {
            c.send("group-sync", "known", new JsonObject());
        }
        return c;
    }

    private static boolean hasMember(JsonObject group, String name) {
        return group.getAsJsonArray("members").asList().stream()
                .anyMatch(m -> m.getAsJsonObject().get("id").getAsString().equals(uuidOf(name).toString()));
    }

    /** Creates a group owned by {@code owner} and brings {@code member} in by invite. */
    private String groupOf(Client owner, Client member) throws Exception {
        owner.send("group-create", "name", "Base", "label", "My Server");
        String id = owner.latestGroup().get("id").getAsString();
        owner.send("group-invite", "group", id, "player", uuidOf(member.name), "name", member.name);
        JsonObject invites = member.await("group-invites", o -> !o.getAsJsonArray("invites").isEmpty());
        assertNotNull(invites, "the invitee hears of the invite");
        assertEquals("Base", invites.getAsJsonArray("invites").get(0).getAsJsonObject().get("name").getAsString());
        member.send("group-answer", "group", id, "accept", true);
        assertNotNull(owner.await("group-state", o -> hasMember(o.getAsJsonObject("group"), member.name)));
        return id;
    }

    /** Writes the client settings and moves the file on in time, so a re-read sees a change. */
    private void clientSettings(Path file, String json, int step) throws Exception {
        Files.writeString(file, json);
        Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(1_000_000L * step));
    }

    /** Has {@code from} share with {@code to} over a trust list and report where it is. */
    private static void shareAndMove(Client from, Client to, int x) {
        from.send("{\"type\":\"trust-update\",\"sharingWith\":[\"" + uuidOf(to.name) + "\"]}");
        from.send("position-update", "x", x, "y", 64, "z", 0, "dimension", "minecraft:overworld");
    }

    private static boolean sawPosition(Client viewer, Client of) throws InterruptedException {
        return viewer.await("position-snapshot", o -> o.getAsJsonArray("entries").asList().stream()
                .anyMatch(e -> e.getAsJsonObject().get("id").getAsString()
                        .equals(uuidOf(of.name).toString()))) != null;
    }

    @Test
    void onlyCurrentClientsAreToldAboutTheSettingsAndOfChanges() throws Exception {
        start();
        Path file = dir.resolve("client-config.json");
        server.useClientConfig(file);
        assertTrue(Files.exists(file), "written out to be edited");
        Client current = connect("current");
        Client older = connect("older", SERVER, Messages.CLIENT_CONFIG_VERSION - 1);
        JsonObject config = current.await("auth-ok", o -> true).getAsJsonObject("config");
        assertTrue(config.get("trustList").getAsBoolean());
        assertEquals("trust", config.getAsJsonArray("banners").get(0).getAsJsonObject().get("tab").getAsString());
        assertNull(older.await("auth-ok", o -> true).get("config"));

        clientSettings(file, "{\"trustList\":false,\"banners\":[{\"tab\":\"hud\",\"before\":\"hud_scale\","
                + "\"text\":\"Hello\"},{\"tab\":\"general\"}]}", 1);
        server.reloadClientConfig();
        JsonObject changed = current.await("client-config", o -> true);
        assertNotNull(changed, "told of the change");
        assertFalse(changed.get("trustList").getAsBoolean());
        assertEquals(1, changed.getAsJsonArray("banners").size(), "a banner with no text is dropped");
        assertFalse(older.saw("client-config"), "an older client is never told");

        clientSettings(file, "{ not json", 2);
        server.reloadClientConfig();
        Client later = connect("later");
        assertFalse(later.await("auth-ok", o -> true).getAsJsonObject("config").get("trustList").getAsBoolean(),
                "an unreadable file keeps the last settings");
    }

    @Test
    void withTrustListsOffACurrentClientHearsOnlyFromItsGroups() throws Exception {
        start();
        Path file = dir.resolve("client-config.json");
        clientSettings(file, "{\"trustList\":false}", 1);
        server.useClientConfig(file);
        Client current = connect("current");
        Client older = connect("older", SERVER, Messages.CLIENT_CONFIG_VERSION - 1);
        Client member = connect("member", SERVER, Messages.CLIENT_CONFIG_VERSION - 1);
        groupOf(current, member);

        shareAndMove(older, current, 1);
        shareAndMove(member, current, 2);
        assertTrue(sawPosition(current, member), "a group member still reaches them");
        assertFalse(current.got.stream().anyMatch(o -> o.toString().contains(uuidOf("older").toString())),
                "an older client's trust list does not");

        shareAndMove(current, older, 3);
        assertTrue(sawPosition(older, current), "older clients are served as before");
    }

    @Test
    void anInviteAcceptedPutsThemInAndBothSeeEachOtherOnline() throws Exception {
        start();
        Client alice = connect("alice");
        Client bob = connect("bob");
        String id = groupOf(alice, bob);

        JsonObject g = bob.latestGroup();
        assertEquals(id, g.get("id").getAsString());
        assertEquals(SERVER, g.get("server").getAsString());
        assertEquals("My Server", g.get("label").getAsString());
        assertEquals(uuidOf("alice").toString(), g.get("owner").getAsString());
        assertNotNull(alice.await("group-presence", o -> o.getAsJsonArray("online").size() == 2),
                "both are on the group's server");
    }

    @Test
    void anInviteSaysWhoIsInTheGroupAndKeepsUpToDate() throws Exception {
        start();
        Client alice = connect("alice");
        Client bob = connect("bob");
        Client carol = connect("carol");
        alice.send("group-create", "name", "Base", "label", "");
        String id = alice.latestGroup().get("id").getAsString();
        alice.send("group-invite", "group", id, "player", uuidOf("carol"), "name", "carol");
        alice.send("group-invite", "group", id, "player", uuidOf("bob"), "name", "bob");
        assertNotNull(carol.await("group-invites", o -> invitedWith(o, "alice", true)));

        bob.send("group-answer", "group", id, "accept", true);
        assertNotNull(carol.await("group-invites", o -> invitedWith(o, "bob", true)),
                "someone who joins after the invite is listed in it");
        alice.send("group-settings", "group", id, "sharing", false);
        assertNotNull(carol.await("group-invites", o -> invitedWith(o, "bob", false)));
    }

    private static boolean invitedWith(JsonObject frame, String member, boolean sharing) {
        return frame.getAsJsonArray("invites").asList().stream().map(e -> e.getAsJsonObject())
                .anyMatch(i -> i.get("sharing").getAsBoolean() == sharing && hasMember(i, member));
    }

    @Test
    void aNewGroupsOwnerIsOnlineInIt() throws Exception {
        start();
        Client alice = connect("alice");
        alice.send("group-create", "name", "Base", "label", "");
        String id = alice.latestGroup().get("id").getAsString();
        assertNotNull(alice.await("group-presence", o -> o.get("group").getAsString().equals(id)
                && o.getAsJsonArray("online").size() == 1), "the creator is online in their new group");
    }

    @Test
    void onlyTheOwnerMayRenameKickOrTransfer() throws Exception {
        start();
        Client alice = connect("alice");
        Client bob = connect("bob");
        String id = groupOf(alice, bob);

        bob.send("group-rename", "group", id, "name", "Mine now");
        bob.send("group-kick", "group", id, "player", uuidOf("alice"));
        Thread.sleep(300);
        assertEquals("Base", alice.latestGroup().get("name").getAsString());
        assertTrue(hasMember(alice.latestGroup(), "alice"));

        alice.send("group-transfer", "group", id, "player", uuidOf("bob"));
        assertNotNull(bob.await("group-state",
                o -> o.getAsJsonObject("group").get("owner").getAsString().equals(uuidOf("bob").toString())));
        bob.send("group-kick", "group", id, "player", uuidOf("alice"));
        assertNotNull(alice.await("group-removed", o -> o.get("group").getAsString().equals(id)),
                "the kicked member is told");
        assertNotNull(bob.await("group-state", o -> !hasMember(o.getAsJsonObject("group"), "alice")));
    }

    @Test
    void membersInviteUnlessTheOwnerTurnsInvitesOff() throws Exception {
        start();
        Client alice = connect("alice");
        Client bob = connect("bob");
        Client carol = connect("carol");
        Client dave = connect("dave");
        String id = groupOf(alice, bob);
        assertTrue(alice.latestGroup().get("invites").getAsBoolean(), "invites are on to begin with");

        bob.send("group-invite", "group", id, "player", uuidOf("carol"), "name", "carol");
        assertNotNull(carol.await("group-invites", o -> !o.getAsJsonArray("invites").isEmpty()),
                "a member may invite while invites are on");

        alice.send("group-settings", "group", id, "invites", false, "sharing", false);
        assertNotNull(alice.await("group-state", o -> !o.getAsJsonObject("group").get("invites").getAsBoolean()
                && !o.getAsJsonObject("group").get("sharing").getAsBoolean()));
        bob.send("group-invite", "group", id, "player", uuidOf("dave"), "name", "dave");
        assertNotNull(bob.await("group-error", o -> o.get("reason").getAsString().equals("owner-invites")));
        alice.send("group-invite", "group", id, "player", uuidOf("dave"), "name", "dave");
        assertNotNull(dave.await("group-invites", o -> !o.getAsJsonArray("invites").isEmpty()),
                "the owner still may");
    }

    private static boolean isAdmin(JsonObject group, String name) {
        return group.getAsJsonArray("admins").asList().stream()
                .anyMatch(a -> a.getAsString().equals(uuidOf(name).toString()));
    }

    @Test
    void anAdminMayKickAndAlwaysInviteButOnlyTheOwnerNamesOne() throws Exception {
        start();
        Client alice = connect("alice");
        Client bob = connect("bob");
        Client carol = connect("carol");
        Client dave = connect("dave");
        String id = groupOf(alice, bob);
        alice.send("group-invite", "group", id, "player", uuidOf("carol"), "name", "carol");
        assertNotNull(carol.await("group-invites", o -> !o.getAsJsonArray("invites").isEmpty()));
        carol.send("group-answer", "group", id, "accept", true);
        assertNotNull(alice.await("group-state", o -> hasMember(o.getAsJsonObject("group"), "carol")));

        bob.send("group-admin", "group", id, "player", uuidOf("carol"), "admin", true);
        bob.send("group-kick", "group", id, "player", uuidOf("carol"));
        Thread.sleep(300);
        assertFalse(isAdmin(alice.latestGroup(), "carol"), "a member can't name an admin");
        assertTrue(hasMember(alice.latestGroup(), "carol"), "or kick");

        alice.send("group-admin", "group", id, "player", uuidOf("bob"), "admin", true);
        assertNotNull(bob.await("group-state", o -> isAdmin(o.getAsJsonObject("group"), "bob")));
        alice.send("group-settings", "group", id, "invites", false);
        assertNotNull(bob.await("group-state", o -> !o.getAsJsonObject("group").get("invites").getAsBoolean()));
        bob.send("group-invite", "group", id, "player", uuidOf("dave"), "name", "dave");
        assertNotNull(dave.await("group-invites", o -> !o.getAsJsonArray("invites").isEmpty()),
                "an admin invites while only the owner may otherwise");

        bob.send("group-kick", "group", id, "player", uuidOf("alice"));
        alice.send("group-admin", "group", id, "player", uuidOf("carol"), "admin", true);
        assertNotNull(bob.await("group-state", o -> isAdmin(o.getAsJsonObject("group"), "carol")));
        bob.send("group-kick", "group", id, "player", uuidOf("carol"));
        Thread.sleep(300);
        assertTrue(hasMember(alice.latestGroup(), "alice"), "an admin can't kick the owner");
        assertTrue(hasMember(alice.latestGroup(), "carol"), "or another admin");

        alice.send("group-admin", "group", id, "player", uuidOf("carol"), "admin", false);
        assertNotNull(bob.await("group-state", o -> hasMember(o.getAsJsonObject("group"), "carol")
                && !isAdmin(o.getAsJsonObject("group"), "carol")));
        bob.send("group-kick", "group", id, "player", uuidOf("carol"));
        assertNotNull(carol.await("group-removed", o -> o.get("group").getAsString().equals(id)));

        stop();
        start();
        Client again = connect("alice");
        assertTrue(isAdmin(again.latestGroup(), "bob"), "admins survive a restart");
    }

    @Test
    void theOwnerLeavingHandsItOnAndTheLastToLeaveEndsIt() throws Exception {
        start();
        Client alice = connect("alice");
        Client bob = connect("bob");
        String id = groupOf(alice, bob);

        alice.send("group-leave", "group", id);
        assertNotNull(bob.await("group-state",
                o -> o.getAsJsonObject("group").get("owner").getAsString().equals(uuidOf("bob").toString())));
        bob.send("group-leave", "group", id);
        assertNotNull(bob.await("group-removed", o -> o.get("group").getAsString().equals(id)));
        Thread.sleep(100);
        assertEquals(0, groupCount());
    }

    @Test
    void groupsSurviveARestartAndAnUpToDateCacheIsNotResent() throws Exception {
        start();
        Client alice = connect("alice");
        Client bob = connect("bob");
        String id = groupOf(alice, bob);
        int rev = alice.latestGroup().get("rev").getAsInt();
        stop();
        assertTrue(Files.size(dir.resolve("groups.bin")) > 0);

        start();
        Client again = new Client("alice", SERVER, Messages.PROTOCOL_VERSION);
        clients.add(again);
        assertTrue(again.connectBlocking(5, TimeUnit.SECONDS));
        assertTrue(again.authed.await(5, TimeUnit.SECONDS));
        JsonObject known = new JsonObject();
        known.addProperty(id, rev);
        known.addProperty("abc123", 1); // a group they are no longer in
        again.send("group-sync", "known", known);
        assertNotNull(again.await("group-removed", o -> o.get("group").getAsString().equals("abc123")));
        assertNotNull(again.await("group-presence", o -> o.get("group").getAsString().equals(id)));
        assertFalse(again.saw("group-state"), "a cached group at the current revision is not sent again");

        JsonObject stale = new JsonObject();
        stale.addProperty(id, rev - 1);
        again.send("group-sync", "known", stale);
        assertNotNull(again.await("group-state", o -> hasMember(o.getAsJsonObject("group"), "bob")));
    }

    @Test
    void anOlderClientIsSentNothingAboutGroups() throws Exception {
        start();
        Client alice = connect("alice");
        Client old = connect("old", SERVER, 4);
        alice.send("group-create", "name", "Base", "label", "");
        String id = alice.latestGroup().get("id").getAsString();
        alice.send("group-invite", "group", id, "player", uuidOf("old"), "name", "old");
        old.send("group-create", "name", "Nope", "label", "");
        Thread.sleep(400);
        assertFalse(old.saw("group-"), "a v4 client never hears of groups");
        assertEquals(1, groupCount(), "nor can it make one");
    }

    @Test
    void noGroupIsMadeFromTheMenu() throws Exception {
        start();
        Client alice = connect("alice", "menu", Messages.PROTOCOL_VERSION);
        alice.send("group-create", "name", "Base", "label", "");
        assertNotNull(alice.await("group-error", o -> o.get("reason").getAsString().equals("not-on-server")));
    }

    private int groupCount() throws Exception {
        var f = RelayServer.class.getDeclaredField("groups");
        f.setAccessible(true);
        return ((Groups) f.get(server)).size();
    }

    @Test
    void groupChatReachesTheOtherMembersWhereverTheyPlayButNotOutsiders() throws Exception {
        start();
        Client alice = connect("alice");
        Client bob = connect("bob", "elsewhere:25565", Messages.PROTOCOL_VERSION);
        Client carol = connect("carol");
        String id = groupOf(alice, bob);

        alice.send("group-chat", "group", id, "text", "  hello team  ");
        JsonObject heard = bob.await("group-chat", o -> !o.has("kind"));
        assertNotNull(heard, "a member on another server still hears it");
        assertEquals(id, heard.get("group").getAsString());
        assertEquals(uuidOf("alice").toString(), heard.get("from").getAsString());
        assertEquals("hello team", heard.get("text").getAsString());

        carol.send("group-chat", "group", id, "text", "let me in");
        Thread.sleep(300);
        assertNull(alice.await("group-chat", o -> !o.has("kind")),
                "the sender doesn't hear itself, nor does an outsider get through");
        assertFalse(carol.saw("group-chat"));
        assertEquals(3, heard.get("seq").getAsLong(), "after the invite and the join");
        JsonObject joined = alice.await("group-chat", o -> o.has("kind") && "joined".equals(o.get("kind").getAsString()));
        assertNotNull(joined, "the group hears who joined");
        assertEquals(uuidOf("bob").toString(), joined.get("from").getAsString());
        assertNotNull(alice.await("group-chat", o -> o.has("kind") && "invited".equals(o.get("kind").getAsString())),
                "and who was invited");

        alice.send("group-chat", "group", id, "text", "echo me", "echo", true);
        JsonObject echoed = alice.await("group-chat", o -> !o.has("kind"));
        assertNotNull(echoed, "a sender that asks gets its own line back");
        assertEquals(4, echoed.get("seq").getAsLong());
        assertTrue(echoed.get("color").getAsString().startsWith("#"), "with its ping colour");

        bob.send("group-history", "group", id);
        JsonObject history = bob.await("group-history", o -> true);
        assertNotNull(history, "a member gets the history");
        assertEquals(4, history.getAsJsonArray("lines").size());
        assertEquals("hello team", history.getAsJsonArray("lines").get(2).getAsJsonObject().get("text").getAsString());
        assertEquals("invited", history.getAsJsonArray("lines").get(0).getAsJsonObject().get("kind").getAsString());
        carol.send("group-history", "group", id);
        Thread.sleep(300);
        assertFalse(carol.saw("group-history"), "an outsider gets none");
    }
}
