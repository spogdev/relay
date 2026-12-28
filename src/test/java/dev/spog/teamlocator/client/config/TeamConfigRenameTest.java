package dev.spog.teamlocator.client.config;

import dev.spog.teamlocator.client.trust.TrustEntry;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TeamConfigRenameTest {
    private static final UUID ID = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    @Test
    void renamesOnlyThatPlayer() {
        TeamConfig.TrustList list = new TeamConfig.TrustList();
        list.trusted.add(new TrustEntry(ID, "OldName"));
        list.trusted.add(new TrustEntry(UUID.randomUUID(), "Someone"));

        assertTrue(list.rename(ID, "NewName"));
        assertEquals("NewName", list.trusted.get(0).name);
        assertEquals("Someone", list.trusted.get(1).name, "nobody else is renamed");
        assertFalse(list.rename(ID, "NewName"), "nothing to change the second time");
    }
}
