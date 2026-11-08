package dev.spog.teamlocator.client.render;

import dev.spog.teamlocator.TeamLocatorConstants;
import dev.spog.teamlocator.client.PingKind;
import dev.spog.teamlocator.client.PingPalette;
import dev.spog.teamlocator.client.PingWheel;
import dev.spog.teamlocator.client.RelayLang;
import dev.spog.teamlocator.client.TeamLocatorClient;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.util.Identifier;

/**
 * Draws the ping wheel in the middle of the screen while it is open: a dark disc split into one
 * slice per ping kind, each with its icon in the player's ping colour, and a circle at the centre
 * for "nothing". The selected slice, or the centre, is lit, and the selected kind's name shows
 * beneath the wheel. The slices fill the whole disc, so there is no space that selects nothing.
 */
@Environment(EnvType.CLIENT)
public final class PingWheelRenderer implements HudElement {
    public static final Identifier ID =
            Identifier.of(TeamLocatorConstants.MOD_ID, "ping_wheel");

    private static final int RADIUS = 46;
    private static final int CENTRE_RADIUS = 12;
    /** From the wheel's centre to each icon: halfway across its slice. */
    private static final int ICON_DISTANCE = (RADIUS + CENTRE_RADIUS) / 2;
    private static final int ICON = 16;
    /** The gap left between slices and round the centre, in pixels. */
    private static final double DIVIDER = 1.0;

    private static final int BACKGROUND = 0x99000000;
    private static final int IDLE = 0x30FFFFFF;
    private static final int LIT = 0x90FFFFFF;
    private static final int LABEL = 0xFFFFFFFF;

    @Override
    public void render(DrawContext graphics, RenderTickCounter delta) {
        PingWheel wheel = PingWheel.INSTANCE;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (!wheel.isOpen() || mc.getSession() == null) {
            return;
        }
        int cx = graphics.getScaledWindowWidth() / 2;
        int cy = graphics.getScaledWindowHeight() / 2;
        PingKind selected = wheel.selected();
        PingKind[] kinds = PingKind.values();
        int tint = PingPalette.argb(PingPalette.forPlayer(mc.getSession().getUuidOrNull(),
                TeamLocatorClient.CONFIG.pingColorIndex));

        disc(graphics, cx, cy, RADIUS, BACKGROUND);
        // Each slice, a row of pixels at a time: the runs of a row that fall in the same slice.
        for (int dy = -RADIUS; dy < RADIUS; dy++) {
            double y = dy + 0.5;
            int half = (int) Math.round(Math.sqrt(RADIUS * RADIUS - y * y));
            int runStart = -half;
            int runSlot = slot(-half + 0.5, y, kinds.length);
            for (int dx = -half + 1; dx <= half; dx++) {
                int s = dx == half ? Integer.MIN_VALUE : slot(dx + 0.5, y, kinds.length);
                if (s != runSlot) {
                    if (runSlot >= 0) {
                        graphics.fill(cx + runStart, cy + dy, cx + dx, cy + dy + 1,
                                kinds[runSlot] == selected ? LIT : IDLE);
                    }
                    runStart = dx;
                    runSlot = s;
                }
            }
        }
        disc(graphics, cx, cy, CENTRE_RADIUS, selected == null ? LIT : IDLE);

        for (int i = 0; i < kinds.length; i++) {
            double angle = PingWheel.angle(i, kinds.length);
            int sx = cx + (int) Math.round(Math.sin(angle) * ICON_DISTANCE);
            int sy = cy - (int) Math.round(Math.cos(angle) * ICON_DISTANCE);
            graphics.drawTexture(RenderPipelines.GUI_TEXTURED, kinds[i].texture, sx - ICON / 2, sy - ICON / 2,
                    0, 0, ICON, ICON, ICON, ICON, tint);
        }

        if (selected != null) {
            graphics.drawCenteredTextWithShadow(mc.textRenderer, RelayLang.text(selected.labelKey), cx, cy + RADIUS + 4,
                    LABEL);
        }
    }

    /**
     * Which slice a point of the wheel is in, from its centre, or -1 for the centre circle and the
     * thin gaps that divide the slices from it and from each other.
     */
    private static int slot(double x, double y, int count) {
        if (Math.hypot(x, y) < CENTRE_RADIUS + DIVIDER) {
            return -1;
        }
        int slot = PingWheel.nearest(x, y, count);
        // Distance from the nearest edge between slices, which run out from the centre.
        double angle = Math.atan2(x, -y) - PingWheel.angle(slot, count);
        double fromMiddle = Math.abs(Math.IEEEremainder(angle, 2 * Math.PI));
        double toEdge = Math.PI / count - fromMiddle;
        return Math.hypot(x, y) * Math.sin(toEdge) < DIVIDER ? -1 : slot;
    }

    /** A filled circle, one row of pixels at a time. */
    private static void disc(DrawContext graphics, int cx, int cy, int radius, int argb) {
        for (int dy = -radius; dy < radius; dy++) {
            double y = dy + 0.5;
            int half = (int) Math.round(Math.sqrt(radius * radius - y * y));
            graphics.fill(cx - half, cy + dy, cx + half, cy + dy + 1, argb);
        }
    }
}
