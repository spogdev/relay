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
 * Draws the ping wheel in the middle of the screen while it is open: a dark disc, a small circle at
 * its centre for "nothing", and each ping kind round it with its icon in the player's ping colour.
 * Whatever is selected is lit, and its name shows beneath the wheel.
 */
@Environment(EnvType.CLIENT)
public final class PingWheelRenderer implements HudElement {
    public static final Identifier ID =
            Identifier.of(TeamLocatorConstants.MOD_ID, "ping_wheel");

    private static final int RADIUS = 46;
    private static final int CENTRE_RADIUS = 8;
    private static final int SLOT_RADIUS = 13;
    /** From the wheel's centre to the middle of each slot. */
    private static final int SLOT_DISTANCE = 29;
    private static final int ICON = 16;

    private static final int BACKGROUND = 0x99000000;
    private static final int IDLE = 0x40FFFFFF;
    private static final int LIT = 0xB0FFFFFF;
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
        int tint = PingPalette.argb(PingPalette.forPlayer(mc.getSession().getUuidOrNull(),
                TeamLocatorClient.CONFIG.pingColorIndex));

        disc(graphics, cx, cy, RADIUS, BACKGROUND);
        disc(graphics, cx, cy, CENTRE_RADIUS, selected == null ? LIT : IDLE);

        PingKind[] kinds = PingKind.values();
        for (int i = 0; i < kinds.length; i++) {
            double angle = PingWheel.angle(i, kinds.length);
            int sx = cx + (int) Math.round(Math.sin(angle) * SLOT_DISTANCE);
            int sy = cy - (int) Math.round(Math.cos(angle) * SLOT_DISTANCE);
            disc(graphics, sx, sy, SLOT_RADIUS, kinds[i] == selected ? LIT : IDLE);
            graphics.drawTexture(RenderPipelines.GUI_TEXTURED, kinds[i].texture, sx - ICON / 2, sy - ICON / 2,
                    0, 0, ICON, ICON, ICON, ICON, tint);
        }

        if (selected != null) {
            graphics.drawCenteredTextWithShadow(mc.textRenderer, RelayLang.text(selected.labelKey), cx, cy + RADIUS + 4,
                    LABEL);
        }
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
