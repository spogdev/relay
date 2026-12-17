package dev.spog.teamlocator.client;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpdateCheckerTest {
    @Test
    void comparesNumbersNotText() {
        assertTrue(UpdateChecker.compare("0.10.0", "0.9.0") > 0);
        assertTrue(UpdateChecker.compare("0.5.0", "0.4.12") > 0);
        assertEquals(0, UpdateChecker.compare("0.5", "0.5.0"));
    }

    @Test
    void aReleaseIsNewerThanItsPreRelease() {
        assertTrue(UpdateChecker.compare("0.5.0", "0.5.0-beta") > 0);
        assertTrue(UpdateChecker.compare("0.5.1-beta", "0.5.0") > 0);
    }

    @Test
    void theMinecraftVersionIsNotPartOfOurs() {
        assertEquals("0.5.0", UpdateChecker.release("0.5.0+26.3"));
        assertEquals("0.5.0", UpdateChecker.release("0.5.0"));
    }

    @Test
    void countsTheReleasesNewerThanThisOne() {
        JsonArray versions = new Gson().fromJson("""
                [{"version_number": "0.4.0+26.3"}, {"version_number": "0.5.1+26.3"},
                 {"version_number": "0.5.0+26.3"}, {"version_number": "0.6.0+26.3"},
                 {"version_number": "0.6.0+26.3.1"}]""", JsonArray.class);
        assertEquals(2, UpdateChecker.behind(versions, "0.5.0+26.3"));
        assertEquals(0, UpdateChecker.behind(versions, "0.6.0+26.3"));
    }
}
