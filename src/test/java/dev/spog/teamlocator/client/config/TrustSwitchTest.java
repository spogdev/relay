package dev.spog.teamlocator.client.config;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import dev.spog.teamlocator.client.RelaySettings;
import dev.spog.teamlocator.client.trust.TrustEntry;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the relay's trust list switch does to the config, and what it keeps of the frame. */
class TrustSwitchTest {
    private static final UUID ID = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    private static TeamConfig configWith(boolean trustList) {
        TeamConfig config = new TeamConfig();
        TrustEntry entry = new TrustEntry(ID, "Notch");
        config.global.trusted.add(entry);
        config.relaySettings = new RelaySettings();
        config.relaySettings.trustList = trustList;
        return config;
    }

    /** The sets themselves need the game's groups, so {@code ConfigScreenGameTest} covers those. */
    @Test
    void switchedOffAnEntryDecidesNothingAndIsKept() {
        assertNotNull(configWith(true).trustEntry(ID));
        TeamConfig off = configWith(false);
        assertNull(off.trustEntry(ID));
        assertEquals(1, off.global.trusted.size(), "the saved list is left alone");
    }

    @Test
    void theSwitchAndListsSurviveSaving() {
        TeamConfig read = new Gson().fromJson(new Gson().toJson(configWith(false)), TeamConfig.class);
        assertFalse(read.trustListEnabled());
        assertEquals(1, read.global.trusted.size());
        assertTrue(new TeamConfig().trustListEnabled(), "on until a relay says otherwise");
    }

    @Test
    void theRelaysFrameIsBoundedAndStripped() {
        RelaySettings read = RelaySettings.parse(JsonParser.parseString("""
                {"type":"client-config","banners":[
                  {"tab":"hud","text":"a\\u00a7cred\\nnext\\u0007"},
                  {"tab":"hud","text":"   "},
                  {"text":"no tab"},
                  null]}""").getAsJsonObject());
        assertNotNull(read);
        assertTrue(read.trustList, "left out means on");
        assertEquals(1, read.banners.size());
        assertEquals("acred\nnext", read.banners.get(0).text);
    }
}
