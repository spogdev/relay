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
    /** A pixel taller than a capital letter at each end, so its middle can sit on the text's. */
    private static final int WIDTH = 10;
    private static final int HEIGHT = 9;
    /** How far the crown moves the name along: itself and the gap after it. */
    public static final int SPACE = WIDTH + 3;

    private OwnerIcon() {
    }

    /** The crown at {@code x}, centred on the capitals of a line of text at {@code textY}. */
    public static void draw(GuiGraphicsExtractor graphics, int x, int textY) {
        draw(graphics, x, textY, 255);
    }

    /** The same, faded to {@code alpha}. */
    public static void draw(GuiGraphicsExtractor graphics, int x, int textY, int alpha) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, CROWN, x, textY - 1, 0, 0, WIDTH, HEIGHT, WIDTH, HEIGHT,
                (alpha << 24) | GOLD);
    }
}
