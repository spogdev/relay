package dev.spog.teamlocator.client.groups;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A group this player is in, as the relay last sent it. Cached on disk between sessions, so the
 * menu can list groups before the relay answers and the relay only resends what changed.
 * Field names match the relay's {@code group-state} frame, so it is read straight from it.
 */
public final class Group {
    public String id;
    public int rev;
    public String name;
    /** The relay scope of the group's server: its resolved {@code ip:port}. */
    public String server;
    /** What the owner's server list called that server when the group was made. */
    public String label;
    public String owner;
    /** Whether members share coordinates with each other by default, or only pings and chat. */
    public boolean sharing = true;
    /** Whether any member may invite; if not, only the owner may. */
    public boolean invites = true;
    public List<Member> members = new ArrayList<>();
    /** Invited and not yet answered. */
    public List<Member> invited = new ArrayList<>();
    /** The UUIDs of members the owner made admins: they may kick members, and always invite. */
    public List<String> admins = new ArrayList<>();

    public static final class Member {
        public String id;
        public String name;

        public UUID uuid() {
            return UUID.fromString(id);
        }
    }

    public boolean ownedBy(UUID player) {
        return player != null && player.toString().equals(owner);
    }

    public boolean isAdmin(UUID player) {
        return player != null && admins != null && admins.contains(player.toString());
    }

    public boolean has(UUID player) {
        String s = player.toString();
        for (Member m : members) {
            if (s.equals(m.id)) {
                return true;
            }
        }
        return false;
    }

    /** A heading for the group's server: its address, as this player's server list has it. */
    public String serverHeading() {
        return Groups.address(server);
    }
}
