package dev.spog.teamlocator.client.config;

import dev.spog.teamlocator.client.trust.TrustEntry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A config saved by Relay 0.5.0, the last public release, loads into this version with nothing lost. */
class TeamConfigUpgradeTest {
    /** Shaped like 0.5.0's relay.json: trust lists, a per-server choice, and settings changed from their defaults. */
    private static final String RELAY_0_5_0 = """
            {
              "activeMode": "SERVER",
              "serverModes": {"play.example.net": "SERVER"},
              "globalShareEnabled": false,
              "shareArmor": false,
              "shareHealth": false,
              "chatEnabled": false,
              "chatPrefix": "!",
              "hudScale": 1.5,
              "hudAlign": "RIGHT",
              "hudArmorDisplay": "OFF",
              "hudPrimaryColor": "#FF0000",
              "pingColorIndex": 3,
              "global": {"trusted": [
                {"uuid": "069a79f4-44e9-4726-a5be-fca90e38aaf5", "name": "Notch", "hidden": false, "mutePings": true}
              ]},
              "servers": {"play.example.net": {"trusted": [
                {"uuid": "853c80ef-3c37-49fd-aa49-938b674adae6", "name": "jeb_", "hidden": true, "mutePings": false}
              ]}}
            }
            """;

    @Test
    void keepsEverySettingAndTrustList() {
        TeamConfig cfg = TeamConfig.parse(RELAY_0_5_0);
        assertNotNull(cfg);
        assertEquals(TeamConfig.Mode.SERVER, cfg.activeMode);
        assertEquals(TeamConfig.Mode.SERVER, cfg.serverModes.get("play.example.net"));
        assertFalse(cfg.globalShareEnabled);
        assertFalse(cfg.shareArmor);
        assertFalse(cfg.shareHealth);
        assertFalse(cfg.chatEnabled);
        assertEquals("!", cfg.chatPrefix);
        assertEquals(1.5, cfg.hudScale);
        assertEquals(TeamConfig.HudAlign.RIGHT, cfg.hudAlign);
        assertEquals(TeamConfig.ArmorDisplay.OFF, cfg.hudArmorDisplay);
        assertEquals("#FF0000", cfg.hudPrimaryColor);
        assertEquals(3, cfg.pingColorIndex);
        assertEquals(1, cfg.global.trusted.size());
        assertEquals("Notch", cfg.global.trusted.get(0).name);
        assertTrue(cfg.global.trusted.get(0).mutePings);
        TrustEntry jeb = cfg.servers.get("play.example.net").trusted.get(0);
        assertEquals("jeb_", jeb.name);
        assertTrue(jeb.hidden);
    }

    @Test
    void fillsInWhatIsNewSinceThen() {
        TeamConfig cfg = TeamConfig.parse(RELAY_0_5_0);
        assertNotNull(cfg.groupPrefs);
        assertNotNull(cfg.nicknames);
        assertNotNull(cfg.knownServers);
        assertNotNull(cfg.serverAddresses);
        assertEquals(TeamConfig.ChatForwarding.ENABLED, cfg.chatForwarding);
        assertEquals(TeamConfig.InvitesFrom.EVERYONE, cfg.invitesFrom);
        assertEquals(TeamConfig.DefaultGroupChat.LAST_SENT, cfg.defaultGroupChat);
        assertEquals(TeamConfig.ButtonCorner.BOTTOM_RIGHT, cfg.groupsButtonPosition);
        assertTrue(cfg.groupsButton);
        assertTrue(cfg.toastGroupInvite);
    }

    @Test
    void forwardingSwitchedOffStaysOff() {
        TeamConfig cfg = TeamConfig.parse("{\"groupChatForwarding\": false}");
        assertEquals(TeamConfig.ChatForwarding.DISABLED, cfg.chatForwarding);
        assertNull(cfg.groupChatForwarding);
        assertEquals(TeamConfig.ChatForwarding.ENABLED, TeamConfig.parse("{\"groupChatForwarding\": true}").chatForwarding);
    }
}
