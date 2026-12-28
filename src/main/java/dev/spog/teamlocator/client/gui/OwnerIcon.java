package dev.spog.teamlocator.client.gui;

import dev.spog.teamlocator.TeamLocatorConstants;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/** The crown a group's owner wears, between their face and their name. */
@Environment(EnvType.CLIENT)
public final class OwnerIcon {
    private static final Identifier CROWN =
            Identifier.fromNamespaceAndPath(TeamLocatorConstants.MOD_ID, "textures/owner.png");
    private static final int GOLD = 0xFFC83D;
    /** The texture's size, drawn one for one: its seven rows of crown cover a capital letter's. */
    private static final int SIZE = 8;
    /** How far the crown moves the name along: itself and the gap after it. */
    public static final int SPACE = SIZE + 3;

    private OwnerIcon() {
    }

    /** The crown at {@code x}, centred on the capitals of a line of text at {@code textY}. */
    public static void draw(GuiGraphicsExtractor graphics, int x, int textY) {
        draw(graphics, x, textY, 255);
    }

    /** The same, faded to {@code alpha}. */
    public static void draw(GuiGraphicsExtractor graphics, int x, int textY, int alpha) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, CROWN, x, textY, 0, 0, SIZE, SIZE, SIZE, SIZE,
                (alpha << 24) | GOLD);
    }
}
