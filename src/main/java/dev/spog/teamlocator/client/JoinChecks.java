package dev.spog.teamlocator.client;

import dev.spog.teamlocator.client.config.TeamConfig;
import dev.spog.teamlocator.client.groups.Group;
import dev.spog.teamlocator.client.groups.Groups;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** What a player should be warned about before accepting a group invite. */
@Environment(EnvType.CLIENT)
public final class JoinChecks {
    private JoinChecks() {
    }

    /**
     * The names of the group's members this player has blocked. A relay from before invites listed
     * members still says who owns the group, so at least they are checked.
     */
    public static List<String> blockedIn(TeamConfig config, Groups.Invite invite) {
        List<String> names = new ArrayList<>();
        if (invite.members() == null) {
            if (config.isBlocked(invite.fromUuid())) {
                names.add(invite.from());
            }
            return names;
        }
        for (Group.Member m : invite.members()) {
            UUID id;
            try {
                id = m.uuid();
            } catch (RuntimeException e) {
                continue;
            }
            if (config.isBlocked(id)) {
                names.add(m.name != null ? m.name : config.blocked.get(id.toString()));
            }
        }
        return names;
    }

    /** Whether to ask before joining starts sharing: location is on, for this player and the group. */
    public static boolean warnsSharing(TeamConfig config, Groups.Invite invite) {
        return config.globalShareEnabled && !config.shareWarningDismissed && invite.shares();
    }

    public static boolean needed(TeamConfig config, Groups.Invite invite) {
        return !blockedIn(config, invite).isEmpty() || warnsSharing(config, invite);
    }

    /** {@code a, b and c}. */
    public static String list(List<String> items) {
        if (items.size() < 2) {
            return String.join("", items);
        }
        return String.join(", ", items.subList(0, items.size() - 1))
                + " " + RelayLang.text("relay.join.and").getString() + " " + items.get(items.size() - 1);
    }
}
