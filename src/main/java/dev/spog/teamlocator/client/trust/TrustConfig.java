package dev.spog.teamlocator.client.trust;


import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The trust lists' share of the config: what is saved, and what they add to the sets the relay is
 * sent. Every answer the rest of the mod asks for is empty while the relay has them switched off;
 * the lists themselves are kept, for if it switches them back on.
 */
public abstract class TrustConfig {
    public enum Mode { SERVER, GLOBAL }

    /** A named trust list (a set of entries). */
    public static class TrustList {
        public List<TrustEntry> trusted = new ArrayList<>();

        /** Updates the name saved for this player, returning whether it changed. */
        public boolean rename(UUID id, String name) {
            boolean changed = false;
            for (TrustEntry e : trusted) {
                try {
                    if (e.uuid().equals(id) && !name.equals(e.name)) {
                        e.name = name;
                        changed = true;
                    }
                } catch (RuntimeException ignored) {
                    // corrupt uuid string in config; skip
                }
            }
            return changed;
        }
    }

    // ---- persisted fields (Gson) ----
    /**
     * The active-list choice for the current scope. Kept as a live field rather than read from
     * {@link #serverModes} on every access so the menu and singleplayer still have a mode, and so
     * an older config's single choice carries forward. {@link #onTrustScope} swaps it to the
     * joined server's remembered choice.
     */
    public Mode activeMode = Mode.GLOBAL;
    /** Remembered active-list choice per server key, so rejoining a server restores its mode. */
    public Map<String, Mode> serverModes = new HashMap<>();
    public TrustList global = new TrustList();
    public Map<String, TrustList> servers = new HashMap<>();

    /** False once the relay has switched trust lists off. */
    public abstract boolean trustListEnabled();

    public abstract void save();

    /** The key the current server's list is saved under, or null at the menu. */
    protected abstract String serverKey();

    // ---- what the rest of the mod asks ----

    /** This player's entry in the selected list, which then decides for them; null if there is none. */
    public TrustEntry trustEntry(UUID id) {
        TrustList list = trustListEnabled() ? activeList() : null;
        return list != null ? entryIn(list, id) : null;
    }

    /** Adds everyone on the selected list who is not hidden. */
    protected void addTrustSharing(Set<UUID> out) {
        TrustList list = trustListEnabled() ? activeList() : null;
        if (list == null) {
            return;
        }
        for (TrustEntry e : list.trusted) {
            if (!e.hidden) {
                out.add(e.uuid());
            }
        }
    }

    /** Adds everyone on the global list and the selected one, hidden entries included. */
    protected void addTrustAlerts(Set<UUID> out) {
        if (!trustListEnabled()) {
            return;
        }
        for (TrustEntry e : global.trusted) {
            out.add(e.uuid());
        }
        TrustList list = activeList();
        if (list != null && list != global) {
            for (TrustEntry e : list.trusted) {
                out.add(e.uuid());
            }
        }
    }

    /**
     * Adds those muted on the selected list; the global list stands in when there is no server list
     * to select, at the menu.
     */
    protected void addTrustMutes(Set<UUID> out) {
        if (!trustListEnabled()) {
            return;
        }
        TrustList list = activeList();
        for (TrustEntry e : (list != null ? list : global).trusted) {
            if (e.mutePings) {
                out.add(e.uuid());
            }
        }
    }

    /** The name cached on any list's entry for this player, global first; null if there is none. */
    protected String trustName(UUID id) {
        if (!trustListEnabled()) {
            return null;
        }
        String name = nameIn(global, id);
        for (var each = servers.values().iterator(); name == null && each.hasNext(); ) {
            name = nameIn(each.next(), id);
        }
        return name;
    }

    /** Updates the name saved for this player on every list they are on; the caller saves. */
    protected boolean renameTrusted(UUID id, String name) {
        boolean changed = global.rename(id, name);
        for (TrustList list : servers.values()) {
            changed |= list.rename(id, name);
        }
        return changed;
    }

    // ---- the lists themselves ----

    /** The trust list backing the current active mode, creating the per-server list on demand. */
    public TrustList activeList() {
        if (activeMode == Mode.GLOBAL) {
            return global;
        }
        String key = serverKey();
        if (key == null) {
            return null; // not connected: the server list is unavailable
        }
        return servers.computeIfAbsent(key, k -> new TrustList());
    }

    /** This player's entry in {@code list}, or null. */
    public static TrustEntry entryIn(TrustList list, UUID id) {
        for (TrustEntry e : list.trusted) {
            try {
                if (e.uuid().equals(id)) {
                    return e;
                }
            } catch (RuntimeException ignored) {
                // a corrupt uuid in the config; not them
            }
        }
        return null;
    }

    private static String nameIn(TrustList list, UUID id) {
        TrustEntry e = entryIn(list, id);
        return e != null && e.name != null && !e.name.isBlank() ? e.name : null;
    }

    /**
     * The player picked an active list: use it, remember it for this server so the next join
     * restores it, and save. The caller pushes the new sharing set to the relay.
     */
    public void chooseActiveMode(Mode mode) {
        activeMode = mode;
        rememberActiveMode();
        save();
    }

    /** Record the user's active-list choice for the current server, if we are on one. */
    public void rememberActiveMode() {
        String key = serverKey();
        if (key != null) {
            serverModes.put(key, activeMode);
        }
    }

    /** At the menu there is no server list to be active. */
    public void leaveTrustScope() {
        activeMode = Mode.GLOBAL;
    }

    /**
     * Switches {@link #activeMode} to the joined server's remembered choice. A server never seen
     * keeps the current mode, so the first join after picking a mode inherits it.
     *
     * @param key      what this server is saved under, or null at the menu
     * @param resolved the {@code ip:port} earlier versions saved it under, or null
     */
    protected void onTrustScope(String key, String resolved) {
        if (key == null) {
            leaveTrustScope();
            return;
        }
        adoptResolvedKey(key, resolved);
        activeMode = serverModes.getOrDefault(key, activeMode);
        // Remember the inherited choice so this server is pinned from now on.
        serverModes.put(key, activeMode);
    }

    /**
     * Carries a server's list and active-list choice over from the resolved-IP key earlier versions
     * saved them under to {@code key}, the typed address they are saved under now -- once, the first
     * time this server is joined, and only while nothing is saved under {@code key} yet.
     *
     * <p>Copied, not moved: two typed addresses can share one IP, and each should start from the
     * same list rather than the first one joined taking it. A network that rotates IPs only has its
     * list under the IP it happened to resolve to in that session, so this finds the old list when
     * the IP still matches and starts empty when it does not -- which is no worse than before.
     */
    private void adoptResolvedKey(String key, String legacy) {
        if (legacy == null || legacy.equals(key)) {
            return;
        }
        TrustList old = servers.get(legacy);
        if (old != null && !servers.containsKey(key)) {
            TrustList copy = new TrustList();
            for (TrustEntry e : old.trusted) {
                TrustEntry c = new TrustEntry();
                c.uuid = e.uuid;
                c.name = e.name;
                c.hidden = e.hidden;
                c.mutePings = e.mutePings;
                copy.trusted.add(c);
            }
            servers.put(key, copy);
        }
        Mode oldMode = serverModes.get(legacy);
        if (oldMode != null && !serverModes.containsKey(key)) {
            serverModes.put(key, oldMode);
        }
    }

    /** Repair nulls that a partial or older JSON file may leave after deserialization. */
    protected void sanitizeTrust() {
        if (activeMode == null) activeMode = Mode.GLOBAL;
        if (serverModes == null) serverModes = new HashMap<>();
        serverModes.values().removeIf(java.util.Objects::isNull);
        if (global == null) global = new TrustList();
        if (global.trusted == null) global.trusted = new ArrayList<>();
        if (servers == null) servers = new HashMap<>();
        servers.values().forEach(l -> {
            if (l.trusted == null) l.trusted = new ArrayList<>();
        });
    }
}
