package dev.spog.teamlocator.client;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.text.MutableText;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import dev.spog.teamlocator.client.groups.Group;
import dev.spog.teamlocator.client.groups.Groups;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code @name} in relay chat, for a player in the group it is said in: drawn in blue wherever a message shows,
 * and a ping for the player it names. An @ of anyone else is plain text.
 */
@Environment(EnvType.CLIENT)
public final class Mentions {
    /** An @ and then what a Minecraft name can be, not following a letter, so an email address is no mention. */
    private static final Pattern MENTION = Pattern.compile("(?<![A-Za-z0-9_])@([A-Za-z0-9_]{1,16})(?![A-Za-z0-9_])");
    private static final Formatting COLOR = Formatting.BLUE;

    private Mentions() {
    }

    /** The names an @ can mention in {@code g}'s chat: its members', lower case. */
    public static Set<String> names(Group g) {
        Set<String> names = new HashSet<>();
        for (Group.Member m : g.members) {
            if (m.name != null) {
                names.add(m.name.toLowerCase(Locale.ROOT));
            }
        }
        return names;
    }

    /** The names an @ can mention in plain relay chat: everyone in a group with this player on this server. */
    public static Set<String> namesHere() {
        Set<String> names = new HashSet<>();
        for (Group g : Groups.here()) {
            names.addAll(names(g));
        }
        return names;
    }

    /** Whether {@code sender} is in a group with this player on this server, so may ping them in relay chat. */
    public static boolean sharesGroupHere(UUID sender) {
        for (Group g : Groups.here()) {
            if (g.has(sender)) {
                return true;
            }
        }
        return false;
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

    /** {@code text} in {@code style}, with each {@code @name} of one of {@code names} (lower case) in it blue. */
    public static MutableText styled(String text, Style style, Set<String> names) {
        MutableText out = Text.empty();
        Matcher m = MENTION.matcher(text);
        int at = 0;
        while (m.find()) {
            if (!names.contains(m.group(1).toLowerCase(Locale.ROOT))) {
                continue;
            }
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
