package dev.spog.teamlocator.relay;

import dev.spog.teamlocator.relay.protocol.Messages;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Player groups: named sets of players on one Minecraft server, whose members each treat the
 * others as trusted. The relay only keeps the groups and tells members when one changes; the trust
 * itself is applied by each member's client, which adds the group to the sharing and alert sets it
 * already sends, so routing here is unchanged.
 *
 * <p>Held in memory, indexed by id and by player, so every lookup is a map read. Saved to one
 * binary file -- UUIDs as two longs, names as UTF, the switches in a byte -- written whole, off the
 * socket threads, a moment after the last change, and swapped in by rename so a crash mid-write
 * leaves the previous file intact.
 *
 * <p>Every group carries a revision, raised on each change. A client caches the groups it is in
 * and names the revisions it has when it connects; only the groups that moved since are sent.
 *
 * <p>Only sessions on {@link Messages#GROUPS_VERSION} or newer are sent anything here; older
 * clients never hear of groups.
 */
final class Groups {
    private static final Logger LOG = LoggerFactory.getLogger(Groups.class);

    /** The file's first four bytes, and the layout version after them. */
    private static final int MAGIC = 0x52475250; // "RGRP"
    private static final int FORMAT = 1;
    /**
     * Marks the admins written after the groups. Kept out of the groups' own layout, so a relay from
     * before there were admins still reads the file, losing only them.
     */
    private static final int ADMINS_MAGIC = 0x52414431; // "RAD1"

    static final int MAX_NAME = 24;
    static final int MAX_LABEL = 48;
    static final int MAX_MEMBERS = 50;
    static final int MAX_INVITES = 25;
    /** How many groups one player may be in, owned or not. */
    static final int MAX_GROUPS_PER_PLAYER = 20;
    /** How many open invites one player may hold. */
    static final int MAX_INVITES_PER_PLAYER = 25;

    private static final byte FLAG_SHARING = 1;
    /** Only the owner may invite. The bit a group that "takes no new members" used to set. */
    private static final byte FLAG_OWNER_INVITES = 2;

    static final class Group {
        final long id;
        int rev;
        String name;
        final String server;
        final String label;
        UUID owner;
        boolean sharing = true;
        /** Whether only the owner may invite; otherwise any member may. */
        boolean ownerInvitesOnly;
        /** Members in joining order, the owner among them, each with the name they last had. */
        final LinkedHashMap<UUID, String> members = new LinkedHashMap<>();
        /** Players invited and not yet answered, with the name the owner gave. */
        final LinkedHashMap<UUID, String> invites = new LinkedHashMap<>();
        /** Members the owner lets kick other members, and invite while only the owner may otherwise. */
        final LinkedHashSet<UUID> admins = new LinkedHashSet<>();

        Group(long id, String name, String server, String label) {
            this.id = id;
            this.name = name;
            this.server = server;
            this.label = label;
        }
    }

    /** Sends to whoever is connected; the server's registry in practice. */
    interface Out {
        /** The live session of {@code player} if it speaks groups, else null. */
        Session session(UUID player);

        void send(Session session, Object message);
    }

    private final Map<Long, Group> byId = new HashMap<>();
    private final Map<UUID, Set<Long>> memberOf = new HashMap<>();
    private final Map<UUID, Set<Long>> invitedTo = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final Out out;
    /** Every group's chat history. */
    private final ChatLog chats;

    /** Where groups are saved, or null to keep them in memory only (tests). */
    private final Path file;
    private final ScheduledExecutorService saver;
    private boolean saveQueued;

    Groups(Path file, Out out, ChatLog chats) {
        this.file = file;
        this.out = out;
        this.chats = chats;
        if (file == null) {
            saver = null;
            return;
        }
        saver = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "relay-groups-save");
            t.setDaemon(true);
            return t;
        });
        try {
            load();
        } catch (IOException e) {
            LOG.error("could not read groups from {}; starting with none", file, e);
        }
    }

    /** Whether {@code a} and {@code b} are both in a group on the server {@code scope}. */
    synchronized boolean together(UUID a, UUID b, String scope) {
        for (Long id : memberOf.getOrDefault(a, Set.of())) {
            Group g = byId.get(id);
            if (g != null && g.server.equals(scope) && g.members.containsKey(b)) {
                return true;
            }
        }
        return false;
    }

    // ---- requests from a client ----

    /** A new group on the sender's server, with them as its owner and only member. */
    synchronized void create(Session s, String name, String label) {
        if (!scoped(s)) {
            error(s, "not-on-server");
            return;
        }
        if (groupsOf(s.uuid()).size() >= MAX_GROUPS_PER_PLAYER) {
            error(s, "too-many-groups");
            return;
        }
        name = name.isEmpty() ? "Group" : name;
        long id;
        do {
            id = random.nextLong() & Long.MAX_VALUE;
        } while (id == 0 || byId.containsKey(id));
        Group g = new Group(id, name, s.scope(), label);
        g.owner = s.uuid();
        g.members.put(s.uuid(), s.profileName());
        byId.put(id, g);
        memberOf.computeIfAbsent(s.uuid(), k -> new HashSet<>()).add(id);
        changed(g);
        // The owner is on the group's server, having made it there: say so now.
        presenceChanged(g);
    }

    synchronized void rename(Session s, String groupId, String name) {
        Group g = owned(s, groupId);
        if (g == null || name.isEmpty() || name.equals(g.name)) {
            return;
        }
        g.name = name;
        changed(g);
    }

    /** {@code invites}: whether every member may invite, or only the owner. */
    synchronized void settings(Session s, String groupId, Boolean sharing, Boolean invites) {
        Group g = owned(s, groupId);
        if (g == null) {
            return;
        }
        if (sharing != null) {
            g.sharing = sharing;
        }
        if (invites != null) {
            g.ownerInvitesOnly = !invites;
        }
        changed(g);
    }

    /** The owner or an admin invites, or any member while the group lets them. */
    synchronized void invite(Session s, String groupId, UUID player, String name) {
        Group g = byId.get(parseId(groupId));
        if (g == null || !g.members.containsKey(s.uuid())
                || g.members.containsKey(player) || g.invites.containsKey(player)) {
            return;
        }
        if (g.ownerInvitesOnly && !s.uuid().equals(g.owner) && !g.admins.contains(s.uuid())) {
            error(s, "owner-invites");
            return;
        }
        if (g.members.size() + g.invites.size() >= MAX_MEMBERS || g.invites.size() >= MAX_INVITES) {
            error(s, "full");
            return;
        }
        Set<Long> theirs = invitedTo.computeIfAbsent(player, k -> new HashSet<>());
        if (theirs.size() >= MAX_INVITES_PER_PLAYER) {
            error(s, "invitee-full");
            return;
        }
        g.invites.put(player, name.isEmpty() ? player.toString().substring(0, 8) : name);
        theirs.add(g.id);
        changed(g);
        sendInvites(player);
        system(g, "invited", player, g.invites.get(player));
    }

    /** The invitee's answer. Accepting puts them in under the name Mojang verified. */
    synchronized void answer(Session s, String groupId, boolean accept) {
        Group g = byId.get(parseId(groupId));
        if (g == null || g.invites.remove(s.uuid()) == null) {
            return;
        }
        dropFrom(invitedTo, s.uuid(), g.id);
        if (accept) {
            if (g.members.size() >= MAX_MEMBERS || groupsOf(s.uuid()).size() >= MAX_GROUPS_PER_PLAYER) {
                error(s, "full");
            } else {
                g.members.put(s.uuid(), s.profileName());
                memberOf.computeIfAbsent(s.uuid(), k -> new HashSet<>()).add(g.id);
            }
        }
        changed(g);
        sendInvites(s.uuid());
        if (accept && g.members.containsKey(s.uuid())) {
            presenceChanged(g);
            system(g, "joined", s.uuid(), s.profileName());
        }
    }

    /** The owner cancels an invite they sent. */
    synchronized void uninvite(Session s, String groupId, UUID player) {
        Group g = owned(s, groupId);
        if (g == null || g.invites.remove(player) == null) {
            return;
        }
        dropFrom(invitedTo, player, g.id);
        changed(g);
        sendInvites(player);
    }

    /** The owner makes a member an admin, or takes it back. */
    synchronized void admin(Session s, String groupId, UUID player, boolean on) {
        Group g = owned(s, groupId);
        if (g == null || player.equals(g.owner) || !g.members.containsKey(player)) {
            return;
        }
        if (on ? g.admins.add(player) : g.admins.remove(player)) {
            changed(g);
        }
    }

    /** The owner removes anyone else; an admin, anyone who is neither the owner nor an admin. */
    synchronized void kick(Session s, String groupId, UUID player) {
        Group g = byId.get(parseId(groupId));
        if (g == null || player.equals(g.owner) || !g.members.containsKey(player)) {
            return;
        }
        if (!s.uuid().equals(g.owner) && !(g.admins.contains(s.uuid()) && !g.admins.contains(player))) {
            return;
        }
        String name = g.members.get(player);
        removeMember(g, player);
        system(g, "kicked", player, name);
    }

    synchronized void transfer(Session s, String groupId, UUID player) {
        Group g = owned(s, groupId);
        if (g == null || player.equals(g.owner) || !g.members.containsKey(player)) {
            return;
        }
        g.owner = player;
        g.admins.remove(player);
        changed(g);
    }

    /** The sender leaves. An owner leaving hands the group to its longest member; the last ends it. */
    synchronized void leave(Session s, String groupId) {
        Group g = byId.get(parseId(groupId));
        if (g == null || !g.members.containsKey(s.uuid())) {
            return;
        }
        String name = g.members.get(s.uuid());
        removeMember(g, s.uuid());
        system(g, "left", s.uuid(), name);
    }

    /**
     * A line the relay writes in the group's chat about {@code who}, sent to every member online,
     * the one who caused it among them. Nothing for a group that has just ended.
     */
    private void system(Group g, String kind, UUID who, String name) {
        if (!byId.containsKey(g.id)) {
            return;
        }
        Session ws = out.session(who);
        String color = ws != null && ws.pingColor != null ? ws.pingColor : colors.get(who);
        ChatLog.Line line = chats.add(g.id, g.name, who, name, "", kind, color);
        Messages.GroupChat message = new Messages.GroupChat(idString(g.id), who.toString(), name, "",
                line.seq(), line.at(), kind, color);
        for (UUID m : g.members.keySet()) {
            Session ms = out.session(m);
            if (ms != null) {
                out.send(ms, message);
            }
        }
    }

    /**
     * A chat message to the group: kept in its history, and sent to every other member connected
     * to the relay, wherever they are playing. The text comes here already sanitised.
     */
    synchronized void chat(Session s, String groupId, String text, String color, boolean echo) {
        Group g = byId.get(parseId(groupId));
        if (g == null || text.isEmpty() || !g.members.containsKey(s.uuid())) {
            return;
        }
        colors.put(s.uuid(), color);
        ChatLog.Line line = chats.add(g.id, g.name, s.uuid(), g.members.get(s.uuid()), text, null, color);
        Messages.GroupChat message = new Messages.GroupChat(idString(g.id), s.uuid().toString(),
                line.name(), text, line.seq(), line.at(), null, color);
        for (UUID m : g.members.keySet()) {
            // The sender too when it asks, so its copy has the colour and place the others got.
            Session ms = m.equals(s.uuid()) && !echo ? null : out.session(m);
            if (ms != null) {
                out.send(ms, message);
            }
        }
    }

    /**
     * Each player's ping colour as last heard, for the lines written about them: a player at the
     * menu sends no positions, so their session has none.
     */
    private final Map<UUID, String> colors = new HashMap<>();

    synchronized void colorOf(UUID player, String color) {
        if (color != null) {
            colors.put(player, color);
        }
    }

    /** A page of the group's chat history, for a member; sent once it has been read. */
    synchronized void history(Session s, String groupId, Long before) {
        Group g = byId.get(parseId(groupId));
        if (g == null || !g.members.containsKey(s.uuid())) {
            return;
        }
        String id = idString(g.id);
        chats.page(g.id, before, page -> {
            List<Messages.GroupHistory.Line> lines = new ArrayList<>();
            for (ChatLog.Line l : page.lines()) {
                lines.add(new Messages.GroupHistory.Line(l.seq(), l.at(), l.from(), l.name(), l.text(),
                        l.kind(), l.color()));
            }
            out.send(s, new Messages.GroupHistory(id, before, lines, page.more()));
        });
    }

    /**
     * A client's cache, as group id to revision: sends every group it is in that it lacks or has an
     * older copy of, drops the ones it is no longer in, then its invites and who is online.
     */
    synchronized void sync(Session s, Map<String, Integer> known) {
        UUID me = s.uuid();
        Set<Long> mine = groupsOf(me);
        for (long id : mine) {
            Group g = byId.get(id);
            // The name Mojang verified this time, should they have changed it.
            String name = s.profileName();
            if (name != null && !name.equals(g.members.get(me))) {
                g.members.put(me, name);
                changed(g);
                continue; // changed() has sent it to everyone, this session included
            }
            Integer rev = known.get(idString(id));
            if (rev == null || rev != g.rev) {
                out.send(s, state(g));
            }
        }
        for (String id : known.keySet()) {
            long parsed = parseId(id);
            if (!mine.contains(parsed)) {
                out.send(s, new Messages.GroupRemoved(id));
            }
        }
        sendInvites(me);
        for (long id : mine) {
            out.send(s, presence(byId.get(id)));
        }
    }

    // ---- connections coming and going ----

    /**
     * Someone connected, left, or moved server: their groups' online lists change. Online means on
     * the group's own server, as that is what a member wants to know.
     */
    synchronized void presenceChanged(UUID player) {
        for (long id : groupsOf(player)) {
            presenceChanged(byId.get(id));
        }
    }

    // ---- internals ----

    private void presenceChanged(Group g) {
        Messages.GroupPresence p = presence(g);
        for (UUID m : g.members.keySet()) {
            Session ms = out.session(m);
            if (ms != null) {
                out.send(ms, p);
            }
        }
    }

    private Messages.GroupPresence presence(Group g) {
        List<String> online = new ArrayList<>();
        for (UUID m : g.members.keySet()) {
            Session ms = out.session(m);
            if (ms != null && g.server.equals(ms.scope())) {
                online.add(m.toString());
            }
        }
        return new Messages.GroupPresence(idString(g.id), online);
    }

    private void removeMember(Group g, UUID player) {
        g.members.remove(player);
        g.admins.remove(player);
        dropFrom(memberOf, player, g.id);
        Session gone = out.session(player);
        if (gone != null) {
            out.send(gone, new Messages.GroupRemoved(idString(g.id)));
        }
        if (g.members.isEmpty()) {
            byId.remove(g.id);
            chats.forget(g.id);
            for (UUID invited : g.invites.keySet()) {
                dropFrom(invitedTo, invited, g.id);
                sendInvites(invited);
            }
            queueSave();
            return;
        }
        if (player.equals(g.owner)) {
            g.owner = g.members.keySet().iterator().next();
            g.admins.remove(g.owner);
        }
        changed(g);
        presenceChanged(g);
    }

    /** Raise the revision, send the group to its members, and save. */
    private void changed(Group g) {
        g.rev++;
        Messages.GroupState st = state(g);
        for (UUID m : g.members.keySet()) {
            Session ms = out.session(m);
            if (ms != null) {
                out.send(ms, st);
            }
        }
        // Invitees see the group's name and owner in their invite, which may just have changed.
        for (UUID invited : g.invites.keySet()) {
            sendInvites(invited);
        }
        queueSave();
    }

    private void sendInvites(UUID player) {
        Session s = out.session(player);
        if (s == null) {
            return;
        }
        List<Messages.GroupInvite> list = new ArrayList<>();
        for (long id : invitedTo.getOrDefault(player, Set.of())) {
            Group g = byId.get(id);
            if (g != null) {
                list.add(new Messages.GroupInvite(idString(id), g.name, g.label, g.server,
                        g.members.get(g.owner), g.owner.toString(), g.sharing,
                        g.members.entrySet().stream()
                                .map(e -> new Messages.GroupMember(e.getKey().toString(), e.getValue()))
                                .toList()));
            }
        }
        out.send(s, new Messages.GroupInvites(list));
    }

    private static Messages.GroupState state(Group g) {
        Messages.GroupInfo info = new Messages.GroupInfo();
        info.id = idString(g.id);
        info.rev = g.rev;
        info.name = g.name;
        info.server = g.server;
        info.label = g.label;
        info.owner = g.owner.toString();
        info.sharing = g.sharing;
        info.invites = !g.ownerInvitesOnly;
        info.members = members(g.members);
        info.invited = members(g.invites);
        info.admins = g.admins.stream().map(UUID::toString).toList();
        return new Messages.GroupState(info);
    }

    private static List<Messages.GroupMember> members(Map<UUID, String> map) {
        List<Messages.GroupMember> list = new ArrayList<>(map.size());
        map.forEach((id, name) -> list.add(new Messages.GroupMember(id.toString(), name)));
        return list;
    }

    private Group owned(Session s, String groupId) {
        Group g = byId.get(parseId(groupId));
        if (g == null || !s.uuid().equals(g.owner)) {
            return null;
        }
        return g;
    }

    private Set<Long> groupsOf(UUID player) {
        return memberOf.getOrDefault(player, Set.of());
    }

    private static boolean scoped(Session s) {
        String scope = s.scope();
        return scope != null && !scope.equals("unknown") && !scope.equals("singleplayer")
                && !scope.equals("menu");
    }

    private void error(Session s, String reason) {
        out.send(s, new Messages.GroupError(reason));
    }

    private static void dropFrom(Map<UUID, Set<Long>> index, UUID player, long id) {
        Set<Long> set = index.get(player);
        if (set != null) {
            set.remove(id);
            if (set.isEmpty()) {
                index.remove(player);
            }
        }
    }

    static String idString(long id) {
        return Long.toHexString(id);
    }

    /** The id named on the wire, or -1 (no group has it) if it is not one. */
    static long parseId(String id) {
        try {
            return id == null ? -1 : Long.parseUnsignedLong(id, 16);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ---- storage ----

    private void queueSave() {
        if (saver == null || saveQueued) {
            return;
        }
        saveQueued = true;
        saver.schedule(this::save, 2, TimeUnit.SECONDS);
    }

    /** Writes every group to a temporary file, then renames it over the real one. */
    private void save() {
        byte[] bytes;
        synchronized (this) {
            saveQueued = false;
            var buffer = new java.io.ByteArrayOutputStream(64 + byId.size() * 160);
            try (DataOutputStream d = new DataOutputStream(buffer)) {
                d.writeInt(MAGIC);
                d.writeByte(FORMAT);
                d.writeInt(byId.size());
                for (Group g : byId.values()) {
                    d.writeLong(g.id);
                    d.writeInt(g.rev);
                    d.writeUTF(g.name);
                    d.writeUTF(g.server);
                    d.writeUTF(g.label);
                    d.writeByte((g.sharing ? FLAG_SHARING : 0) | (g.ownerInvitesOnly ? FLAG_OWNER_INVITES : 0));
                    writeUuid(d, g.owner);
                    writePlayers(d, g.members);
                    writePlayers(d, g.invites);
                }
                d.writeInt(ADMINS_MAGIC);
                List<Group> run = byId.values().stream().filter(group -> !group.admins.isEmpty()).toList();
                d.writeInt(run.size());
                for (Group g : run) {
                    d.writeLong(g.id);
                    d.writeShort(g.admins.size());
                    for (UUID admin : g.admins) {
                        writeUuid(d, admin);
                    }
                }
            } catch (IOException e) {
                throw new IllegalStateException(e); // a byte array does not fail
            }
            bytes = buffer.toByteArray();
        }
        try {
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(tmp, bytes);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            LOG.error("could not save groups to {}", file, e);
        }
    }

    private void load() throws IOException {
        if (!Files.exists(file)) {
            return;
        }
        try (DataInputStream d = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            if (d.readInt() != MAGIC) {
                throw new IOException("not a groups file");
            }
            int format = d.readUnsignedByte();
            if (format != FORMAT) {
                throw new IOException("unknown groups format " + format);
            }
            int count = d.readInt();
            for (int i = 0; i < count; i++) {
                long id = d.readLong();
                int rev = d.readInt();
                Group g = new Group(id, d.readUTF(), d.readUTF(), d.readUTF());
                g.rev = rev;
                int flags = d.readUnsignedByte();
                g.sharing = (flags & FLAG_SHARING) != 0;
                g.ownerInvitesOnly = (flags & FLAG_OWNER_INVITES) != 0;
                g.owner = readUuid(d);
                readPlayers(d, g.members);
                readPlayers(d, g.invites);
                byId.put(id, g);
                for (UUID m : g.members.keySet()) {
                    memberOf.computeIfAbsent(m, k -> new HashSet<>()).add(id);
                }
                for (UUID inv : g.invites.keySet()) {
                    invitedTo.computeIfAbsent(inv, k -> new HashSet<>()).add(id);
                }
            }
            readAdmins(d);
        }
        LOG.info("loaded {} groups from {}", byId.size(), file);
    }

    /** Nothing to read in a file saved before there were admins. */
    private void readAdmins(DataInputStream d) throws IOException {
        try {
            if (d.readInt() != ADMINS_MAGIC) {
                return;
            }
            int count = d.readInt();
            for (int i = 0; i < count; i++) {
                Group g = byId.get(d.readLong());
                int n = d.readUnsignedShort();
                for (int j = 0; j < n; j++) {
                    UUID admin = readUuid(d);
                    if (g != null) {
                        g.admins.add(admin);
                    }
                }
            }
        } catch (EOFException e) {
            // Saved by an older relay.
        }
    }

    private static void writePlayers(DataOutputStream d, Map<UUID, String> players) throws IOException {
        d.writeShort(players.size());
        for (var e : players.entrySet()) {
            writeUuid(d, e.getKey());
            d.writeUTF(e.getValue() == null ? "" : e.getValue());
        }
    }

    private static void readPlayers(DataInputStream d, Map<UUID, String> into) throws IOException {
        int n = d.readUnsignedShort();
        for (int i = 0; i < n; i++) {
            into.put(readUuid(d), d.readUTF());
        }
    }

    private static void writeUuid(DataOutputStream d, UUID id) throws IOException {
        d.writeLong(id.getMostSignificantBits());
        d.writeLong(id.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInputStream d) throws IOException {
        return new UUID(d.readLong(), d.readLong());
    }

    /** Writes anything still waiting, for a clean shutdown. */
    void flush() {
        chats.close();
        if (saver != null) {
            saver.shutdownNow();
            if (saveQueued) {
                save();
            }
        }
    }

    /** For tests: how many groups exist. */
    synchronized int size() {
        return byId.size();
    }
}
