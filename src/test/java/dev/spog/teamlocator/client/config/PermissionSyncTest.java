package dev.spog.teamlocator.client.config;

import dev.spog.teamlocator.client.groups.Group;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** How far a member's Mute and Sharing switches reach under each syncing setting. */
class PermissionSyncTest {
    private static final String BOB = "069a79f4-44e9-4726-a5be-fca90e38aaf5";

    private static Group group(String id, String server) {
        Group g = new Group();
        g.id = id;
        g.server = server;
        return g;
    }

    private final Group base = group("base", "one:1");
    private final Group farm = group("farm", "one:1");
    private final Group away = group("away", "two:2");
    private final List<Group> all = List.of(base, farm, away);

    /** Which groups have Bob muted, in the order base, farm, away. */
    private List<Boolean> muted(TeamConfig config) {
        return all.stream().map(g -> config.restricted(g, BOB, false, all)).toList();
    }

    private TeamConfig mutedInBase(TeamConfig.PermissionSync sync) {
        TeamConfig config = new TeamConfig();
        config.permissionSync = sync;
        config.toggle(base, BOB, false, all);
        return config;
    }

    @Test
    void aSwitchReachesAsFarAsTheSettingSays() {
        assertEquals(List.of(true, false, false), muted(mutedInBase(TeamConfig.PermissionSync.DISABLED)));
        assertEquals(List.of(true, true, false), muted(mutedInBase(TeamConfig.PermissionSync.GROUPS)));
        assertEquals(List.of(true, true, true), muted(mutedInBase(TeamConfig.PermissionSync.GLOBAL)));
    }

    @Test
    void switchingOffClearsEveryGroupItReaches() {
        TeamConfig config = mutedInBase(TeamConfig.PermissionSync.GLOBAL);
        config.toggle(farm, BOB, false, all);
        assertEquals(List.of(false, false, false), muted(config));
    }

    @Test
    void turningSyncingOnKeepsEveryRestrictionAndOffPutsItBack() {
        TeamConfig config = mutedInBase(TeamConfig.PermissionSync.DISABLED);
        config.permissionSync = TeamConfig.PermissionSync.GROUPS;
        assertEquals(List.of(true, true, false), muted(config));
        config.permissionSync = TeamConfig.PermissionSync.DISABLED;
        assertEquals(List.of(true, false, false), muted(config));
    }

    @Test
    void aSyncedMuteOutlastsTheGroupItWasSetIn() {
        TeamConfig config = mutedInBase(TeamConfig.PermissionSync.DISABLED);
        config.forgetGroup(base.id, base.server);
        List<Group> rest = List.of(farm, away);

        assertEquals(false, config.restricted(farm, BOB, false, rest));
        config.permissionSync = TeamConfig.PermissionSync.GROUPS;
        assertEquals(true, config.restricted(farm, BOB, false, rest));
        assertEquals(false, config.restricted(away, BOB, false, rest));
        config.permissionSync = TeamConfig.PermissionSync.GLOBAL;
        assertEquals(true, config.restricted(away, BOB, false, rest));

        config.toggle(away, BOB, false, rest);
        assertEquals(false, config.restricted(farm, BOB, false, rest));
    }

    @Test
    void mutingAndSharingAreSeparate() {
        TeamConfig config = mutedInBase(TeamConfig.PermissionSync.GLOBAL);
        assertEquals(false, config.restricted(base, BOB, true, all));
    }
}
