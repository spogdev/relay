package dev.spog.teamlocator.client;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.text.MutableText;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code @name} in relay chat: drawn in blue wherever a message shows, and a ping for the player it names.
 */
@Environment(EnvType.CLIENT)
public final class Mentions {
    /** An @ and then what a Minecraft name can be, not following a letter, so an email address is no mention. */
    private static final Pattern MENTION = Pattern.compile("(?<![A-Za-z0-9_])@([A-Za-z0-9_]{1,16})(?![A-Za-z0-9_])");
    private static final Formatting COLOR = Formatting.BLUE;

    private Mentions() {
    }

    /** Whether {@code text} has an @ of this player's name, in any case. */
    public static boolean mentionsMe(String text) {
        var user = MinecraftClient.getInstance().getSession();
        if (user == null || text == null) {
            return false;
        }
        String me = user.getUsername().toLowerCase(Locale.ROOT);
        Matcher m = MENTION.matcher(text);
        while (m.find()) {
            if (m.group(1).toLowerCase(Locale.ROOT).equals(me)) {
                return true;
            }
        }
        return false;
    }

    /** {@code text} in {@code style}, with each {@code @name} in it blue. */
    public static MutableText styled(String text, Style style) {
        MutableText out = Text.empty();
        Matcher m = MENTION.matcher(text);
        int at = 0;
        while (m.find()) {
            if (m.start() > at) {
                out.append(Text.literal(text.substring(at, m.start())).setStyle(style));
            }
            out.append(Text.literal(m.group()).setStyle(style.withColor(COLOR)));
            at = m.end();
        }
        if (at < text.length()) {
            out.append(Text.literal(text.substring(at)).setStyle(style));
        }
        return out;
    }

    private static int pings;

    /** The map ping's sound, for a message that names this player. */
    public static void ping() {
        pings++;
        MinecraftClient.getInstance().getSoundManager().play(PositionedSoundInstance.ui(RelaySounds.PING, 1.0f));
    }

    /** For tests: how many mention pings have played. */
    public static int pingsForTest() {
        return pings;
    }
}
