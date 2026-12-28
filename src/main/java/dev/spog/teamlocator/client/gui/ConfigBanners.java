package dev.spog.teamlocator.client.gui;

import net.minecraft.client.gui.cursor.StandardCursors;
import dev.spog.spore.ui.screen.SporeConfigScreen;
import dev.spog.spore.ui.screen.Zone;
import dev.spog.spore.ui.theme.SporeDraw;
import dev.spog.spore.ui.theme.SporeTheme;
import dev.spog.teamlocator.client.RelaySettings;
import dev.spog.teamlocator.client.TeamLocatorClient;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One tab's banners for one draw of it, each above the row it names. Every row asks for its own by
 * name as it is drawn, and {@link #rest} puts whatever no row asked for at the bottom, so a name
 * this version does not have still shows.
 */
@Environment(EnvType.CLIENT)
final class ConfigBanners {
    private static final Pattern LINK = Pattern.compile("\\[([^\\]]*)]\\(groups\\)");

    /** A word to lay out: whether it is part of a link, and whether it follows the last with no space. */
    private record Word(String text, boolean link, boolean glued, int x, int line) {
    }

    private final SporeConfigScreen<?>.Body body;
    private final List<RelaySettings.Banner> left = new ArrayList<>();
    /** Told where each link is drawn, left, top, right, bottom; for the client gametest. */
    private final Consumer<int[]> linkDrawn;

    ConfigBanners(SporeConfigScreen<?>.Body body, String tab, List<RelaySettings.Banner> all,
                  Consumer<int[]> linkDrawn) {
        this.body = body;
        this.linkDrawn = linkDrawn;
        for (RelaySettings.Banner banner : all) {
            if (tab.equalsIgnoreCase(banner.tab)) {
                left.add(banner);
            }
        }
    }

    /** Draws the banners that go above {@code row}. */
    void at(String row) {
        for (var each = left.iterator(); each.hasNext(); ) {
            RelaySettings.Banner banner = each.next();
            if (row.equals(banner.before != null ? banner.before : "top")) {
                draw(banner.text);
                each.remove();
            }
        }
    }

    /** Draws whatever is left. */
    void rest() {
        left.forEach(banner -> draw(banner.text));
        left.clear();
    }

    private void draw(String text) {
        TextRenderer font = body.font();
        int pad = 6;
        int x0 = body.x();
        int right = body.right() - SporeTheme.CARD_PADDING;
        List<Word> words = layOut(font, text, right - x0 - pad * 2);
        int lineH = font.fontHeight + 2;
        int top = body.y() - 2;
        int height = (words.isEmpty() ? 1 : words.get(words.size() - 1).line() + 1) * lineH + pad * 2 - 2;
        SporeDraw.panel(body.graphics(), x0, top, right, top + height, SporeTheme.DANGER_FILL,
                SporeTheme.DANGER_BORDER);
        for (Word word : words) {
            int x = x0 + pad + word.x();
            int y = top + pad + word.line() * lineH;
            if (!word.link()) {
                body.graphics().drawText(font, Text.literal(word.text()), x, y, SporeTheme.DANGER_TEXT, false);
                continue;
            }
            int w = font.getWidth(word.text());
            boolean hovered = SporeDraw.inside(body.mouseX(), body.mouseY(), x, y - 1, w, lineH);
            body.graphics().drawText(font, Text.literal(word.text()).styled(s -> s.withUnderline(true)), x, y,
                    hovered ? SporeTheme.TEXT_HOVER_COLOR : SporeTheme.ACCENT, false);
            linkDrawn.accept(new int[] {x, y - 1, x + w, y + font.fontHeight + 1});
            body.addZone(new Zone(x, y - 1, x + w, y + font.fontHeight + 1,
                    MenuControls.clicking(ConfigBanners::openGroups), StandardCursors.POINTING_HAND));
        }
        body.advance(height + 10);
    }

    /**
     * The words of {@code text} placed within {@code width}. Laid out by hand rather than split by
     * the font, so a link's place is known for its click zone.
     */
    private static List<Word> layOut(TextRenderer font, String text, int width) {
        List<Word> out = new ArrayList<>();
        int space = font.getWidth(" ");
        int line = 0;
        for (String paragraph : text.split("\n", -1)) {
            List<Word> words = new ArrayList<>();
            Matcher link = LINK.matcher(paragraph);
            int from = 0;
            while (link.find()) {
                split(words, paragraph, from, link.start(), false, paragraph.substring(from, link.start()));
                split(words, paragraph, link.start(), link.end(), true, link.group(1));
                from = link.end();
            }
            split(words, paragraph, from, paragraph.length(), false, paragraph.substring(from));
            int x = 0;
            for (Word word : words) {
                // Too long for any line: cut to fit, rather than run out of the box.
                String shown = font.getWidth(word.text()) > width
                        ? font.trimToWidth(word.text(), width) : word.text();
                int w = font.getWidth(shown);
                boolean stick = word.glued() && x > 0;
                int gap = x > 0 && !stick ? space : 0;
                if (!stick && x > 0 && x + gap + w > width) {
                    x = 0;
                    line++;
                    gap = 0;
                }
                out.add(new Word(shown, word.link(), word.glued(), x + gap, line));
                x += gap + w;
            }
            line++;
        }
        return out;
    }

    /** Adds the words of one stretch of {@code paragraph}, plain or a link. */
    private static void split(List<Word> words, String paragraph, int start, int end, boolean link, String text) {
        boolean first = true;
        for (String piece : text.split(" ", -1)) {
            if (!piece.isEmpty()) {
                // Punctuation straight after a link, "groups." say, stays on its line.
                boolean glued = first && start > 0 && paragraph.charAt(start - 1) != ' ';
                words.add(new Word(piece, link, glued, 0, 0));
            }
            first = false;
        }
    }

    /** The Groups menu, over whatever screen is open, which it goes back to. */
    private static void openGroups() {
        MinecraftClient mc = MinecraftClient.getInstance();
        mc.setScreen(new RelayMenuScreen(mc.currentScreen, TeamLocatorClient.CONFIG, mc.world == null,
                RelayMenuScreen.Tab.GROUPS));
    }
}
