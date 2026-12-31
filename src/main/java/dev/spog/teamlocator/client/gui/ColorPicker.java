package dev.spog.teamlocator.client.gui;

import dev.spog.spore.ui.theme.SporeDraw;
import dev.spog.spore.ui.theme.SporeTheme;
import dev.spog.spore.ui.widget.SporeTextBox;
import dev.spog.teamlocator.client.PingPalette;
import dev.spog.teamlocator.client.config.TeamConfig;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.Locale;
import java.util.function.Consumer;

/**
 * A popout for choosing any colour: a square of saturation and brightness, a strip of hues, and
 * the value as hex underneath. The screen that owns it hands it the pointer while it is open.
 */
@Environment(EnvType.CLIENT)
final class ColorPicker {
    private static final int PAD = 6;
    private static final int GAP = 5;
    private static final int SQUARE_W = 110;
    private static final int SQUARE_H = 72;
    private static final int HUE_W = 10;
    private static final int WIDTH = PAD * 2 + SQUARE_W + GAP + HUE_W;
    private static final int HEIGHT = PAD * 2 + SQUARE_H + GAP + SporeTheme.CONTROL_H;

    private enum Held { NONE, SQUARE, HUE }

    private final SporeTextBox hex;
    private final Consumer<String> onPick;
    private boolean open;
    private int left;
    private int top;
    /** Kept here rather than read back from the hex, which forgets the hue of a grey. */
    private float hue;
    private float saturation;
    private float value;
    private Held held = Held.NONE;

    ColorPicker(SporeTextBox hex, Consumer<String> onPick) {
        this.hex = hex;
        this.onPick = onPick;
    }

    /** Opens below the anchor, or above it where there is no room below. */
    void open(int anchorX, int anchorY, int anchorHeight, int screenWidth, int screenHeight, String colour) {
        open = true;
        held = Held.NONE;
        left = Math.clamp(anchorX, 4, Math.max(4, screenWidth - WIDTH - 4));
        int below = anchorY + anchorHeight + 3;
        top = below + HEIGHT <= screenHeight - 4 ? below : Math.max(4, anchorY - 3 - HEIGHT);
        hex.setValue(colour);
        typed(colour);
    }

    void close() {
        open = false;
        held = Held.NONE;
    }

    boolean isOpen() {
        return open;
    }

    boolean contains(double x, double y) {
        return SporeDraw.inside((int) x, (int) y, left, top, WIDTH, HEIGHT);
    }

    boolean overHex(double x, double y) {
        return SporeDraw.inside((int) x, (int) y, left + PAD + SporeTheme.CONTROL_H + GAP, hexTop(),
                hexWidth(), SporeTheme.CONTROL_H);
    }

    /** Takes hold of the square or the strip, if the press is on one. */
    void press(double x, double y) {
        if (SporeDraw.inside((int) x, (int) y, left + PAD, top + PAD, SQUARE_W, SQUARE_H)) {
            held = Held.SQUARE;
        } else if (SporeDraw.inside((int) x, (int) y, hueLeft(), top + PAD, HUE_W, SQUARE_H)) {
            held = Held.HUE;
        }
        drag(x, y);
    }

    /** Follows the pointer with whatever is held, even once it has left it. */
    boolean drag(double x, double y) {
        if (held == Held.NONE) {
            return false;
        }
        float down = (float) Math.clamp((y - top - PAD) / (SQUARE_H - 1), 0.0, 1.0);
        if (held == Held.HUE) {
            hue = down;
        } else {
            saturation = (float) Math.clamp((x - left - PAD) / (SQUARE_W - 1), 0.0, 1.0);
            value = 1 - down;
        }
        String picked = String.format(Locale.ROOT, "#%06x", rgb(hue, saturation, value) & 0xFFFFFF);
        hex.setValue(picked);
        onPick.accept(picked);
        return true;
    }

    boolean release() {
        boolean was = held != Held.NONE;
        held = Held.NONE;
        return was;
    }

    /** Moves the markers to a typed colour; anything short of a whole one is left alone. */
    void typed(String text) {
        String colour = TeamConfig.normalizeColor(text);
        if (colour == null) {
            return;
        }
        int argb = PingPalette.argb(colour);
        float r = (argb >> 16 & 0xFF) / 255f;
        float g = (argb >> 8 & 0xFF) / 255f;
        float b = (argb & 0xFF) / 255f;
        float max = Math.max(r, Math.max(g, b));
        float span = max - Math.min(r, Math.min(g, b));
        value = max;
        saturation = max == 0 ? 0 : span / max;
        if (span > 0) {
            float sixth = max == r ? (g - b) / span : max == g ? (b - r) / span + 2 : (r - g) / span + 4;
            hue = (sixth / 6 + 1) % 1;
        }
    }

    /** Where the square and the strip are, as left, top, width, height and the strip's left. */
    int[] areas() {
        return new int[] {left + PAD, top + PAD, SQUARE_W, SQUARE_H, hueLeft()};
    }

    /** The middle of the hex field, for the client gametest. */
    int[] hexMiddle() {
        return new int[] {left + PAD + SporeTheme.CONTROL_H + GAP + hexWidth() / 2,
                hexTop() + SporeTheme.CONTROL_H / 2};
    }

    void draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, int screenHeight) {
        SporeDraw.roundedPanel(graphics, left, top, left + WIDTH, top + HEIGHT, SporeTheme.CONTROL_RADIUS,
                SporeTheme.CONTROL_FILL_ACTIVE | 0xFF000000, SporeTheme.CONTROL_BORDER);
        int x = left + PAD;
        int y = top + PAD;
        // Each column runs from its full colour down to black, which is what brightness does.
        for (int dx = 0; dx < SQUARE_W; dx++) {
            graphics.fillGradient(x + dx, y, x + dx + 1, y + SQUARE_H,
                    rgb(hue, (float) dx / (SQUARE_W - 1), 1), 0xFF000000);
        }
        for (int dy = 0; dy < SQUARE_H; dy++) {
            graphics.fill(hueLeft(), y + dy, hueLeft() + HUE_W, y + dy + 1,
                    rgb((float) dy / (SQUARE_H - 1), 1, 1));
        }
        int markX = x + Math.round(saturation * (SQUARE_W - 1));
        int markY = y + Math.round((1 - value) * (SQUARE_H - 1));
        ring(graphics, markX - 3, markY - 3, markX + 4, markY + 4, 0xFF000000);
        ring(graphics, markX - 2, markY - 2, markX + 3, markY + 3, 0xFFFFFFFF);
        int hueY = y + Math.round(hue * (SQUARE_H - 1));
        ring(graphics, hueLeft() - 2, hueY - 2, hueLeft() + HUE_W + 2, hueY + 3, 0xFFFFFFFF);

        SporeDraw.roundedFill(graphics, x, hexTop(), x + SporeTheme.CONTROL_H, hexTop() + SporeTheme.CONTROL_H,
                SporeTheme.CONTROL_RADIUS, 0xFFFFFFFF);
        SporeDraw.roundedFill(graphics, x + 1, hexTop() + 1, x + SporeTheme.CONTROL_H - 1,
                hexTop() + SporeTheme.CONTROL_H - 1, SporeTheme.CONTROL_RADIUS, rgb(hue, saturation, value));
        hex.place(graphics, x + SporeTheme.CONTROL_H + GAP, hexTop(), hexWidth(), 0, screenHeight,
                hex.isFocused());
        // The box was parked when the screen drew its widgets, so it is drawn here instead.
        hex.widget().extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    private int hueLeft() {
        return left + PAD + SQUARE_W + GAP;
    }

    private int hexTop() {
        return top + PAD + SQUARE_H + GAP;
    }

    private int hexWidth() {
        return WIDTH - PAD * 2 - SporeTheme.CONTROL_H - GAP;
    }

    private static void ring(GuiGraphicsExtractor graphics, int left, int top, int right, int bottom, int colour) {
        graphics.fill(left, top, right, top + 1, colour);
        graphics.fill(left, bottom - 1, right, bottom, colour);
        graphics.fill(left, top + 1, left + 1, bottom - 1, colour);
        graphics.fill(right - 1, top + 1, right, bottom - 1, colour);
    }

    /** Opaque ARGB for a hue, saturation and brightness, each from 0 to 1. */
    private static int rgb(float h, float s, float v) {
        float sixth = h % 1 * 6;
        int part = (int) sixth;
        float along = sixth - part;
        float low = v * (1 - s);
        float falling = v * (1 - s * along);
        float rising = v * (1 - s * (1 - along));
        float r;
        float g;
        float b;
        switch (part) {
            case 0 -> { r = v; g = rising; b = low; }
            case 1 -> { r = falling; g = v; b = low; }
            case 2 -> { r = low; g = v; b = rising; }
            case 3 -> { r = low; g = falling; b = v; }
            case 4 -> { r = rising; g = low; b = v; }
            default -> { r = v; g = low; b = falling; }
        }
        return 0xFF000000 | Math.round(r * 255) << 16 | Math.round(g * 255) << 8 | Math.round(b * 255);
    }
}
