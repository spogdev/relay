package dev.spog.teamlocator.client;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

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
    private static final ChatFormatting COLOR = ChatFormatting.BLUE;

    private Mentions() {
    }

    /** Whether {@code text} has an @ of this player's name, in any case. */
    public static boolean mentionsMe(String text) {
        var user = Minecraft.getInstance().getUser();
        if (user == null || text == null) {
            return false;
        }
        String me = user.getName().toLowerCase(Locale.ROOT);
        Matcher m = MENTION.matcher(text);
        while (m.find()) {
            if (m.group(1).toLowerCase(Locale.ROOT).equals(me)) {
                return true;
            }
        }
        return false;
    }

    /** {@code text} in {@code style}, with each {@code @name} in it blue. */
    public static MutableComponent styled(String text, Style style) {
        MutableComponent out = Component.empty();
        Matcher m = MENTION.matcher(text);
        int at = 0;
        while (m.find()) {
            if (m.start() > at) {
                out.append(Component.literal(text.substring(at, m.start())).withStyle(style));
            }
            out.append(Component.literal(m.group()).withStyle(style.withColor(COLOR)));
            at = m.end();
        }
        if (at < text.length()) {
            out.append(Component.literal(text.substring(at)).withStyle(style));
        }
        return out;
    }

    private static int pings;

    /** The map ping's sound, for a message that names this player. */
    public static void ping() {
        pings++;
        Minecraft mc = Minecraft.getInstance();
        mc.getSoundManager().play(SimpleSoundInstance.forUI(net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.wrapAsHolder(RelaySounds.PING)));
    }

    /** For tests: how many mention pings have played. */
    public static int pingsForTest() {
        return pings;
    }
}
