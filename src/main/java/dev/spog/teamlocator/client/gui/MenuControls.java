package dev.spog.teamlocator.client.gui;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import dev.spog.spore.ui.screen.SporeConfigScreen;
import dev.spog.spore.ui.screen.Zone;
import dev.spog.spore.ui.theme.SporeDraw;
import dev.spog.spore.ui.theme.SporeTheme;
import dev.spog.teamlocator.client.Skins;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.PlayerSkin;

import java.util.UUID;

/** Buttons and player faces the Relay menu draws in its rows, so they scroll with them. */
@Environment(EnvType.CLIENT)
public final class MenuControls {
    /** Plain red, for text with no button behind it: the theme's danger text reads as pink alone. */
    private static final int RED = 0xFFFF5555;

    private MenuControls() {
    }

    /** What a button does, by its colour: nothing much, lose something, or make something. */
    public enum Tone {
        PLAIN, DANGER, GO
    }

    /** {@code label} with a plus before it, for a button that adds something. */
    public static Component adding(Component label) {
        return Component.literal("+ ").append(label);
    }

    /** A button drawn in a row, so it scrolls with it, coloured by what it does. */
    public static void drawButton(SporeConfigScreen<?>.Body body, int x, int top, int width, Component label,
                           Tone tone, Runnable onPress) {
        boolean hovered = SporeDraw.inside(body.mouseX(), body.mouseY(), x, top, width, SporeTheme.CONTROL_H);
        // Tinted in their colour at rest, strongly filled and lit at the edge under the pointer.
        int fill = switch (tone) {
            case DANGER -> hovered ? SporeTheme.DANGER_FILL_HOVER : SporeTheme.DANGER_FILL;
            case GO -> hovered ? SporeTheme.GO_FILL_HOVER : SporeTheme.GO_FILL;
            case PLAIN -> hovered ? SporeTheme.BUTTON_FILL_HOVER : SporeTheme.BUTTON_FILL;
        };
        int border = switch (tone) {
            case DANGER -> hovered ? SporeTheme.DANGER_TEXT : SporeTheme.DANGER_BORDER;
            case GO -> hovered ? SporeTheme.GO_TEXT : SporeTheme.GO_BORDER;
            case PLAIN -> hovered ? SporeTheme.CONTROL_BORDER_ACTIVE : SporeTheme.CONTROL_BORDER;
        };
        int text = switch (tone) {
            case DANGER -> SporeTheme.DANGER_TEXT;
            case GO -> SporeTheme.GO_TEXT;
            case PLAIN -> SporeTheme.BUTTON_TEXT;
        };
        SporeDraw.panel(body.graphics(), x, top, x + width, top + SporeTheme.CONTROL_H, fill, border);
        SporeDraw.centered(body.graphics(), body.font(), label, x, top, width, SporeTheme.CONTROL_H, text);
        body.addZone(new Zone(x, top, x + width, top + SporeTheme.CONTROL_H, clicking(onPress),
                CursorTypes.POINTING_HAND));
    }

    /** Red text at the right of the current row that acts when clicked, underlined under the pointer. */
    static void drawDangerText(SporeConfigScreen<?>.Body body, Component label, Runnable onPress) {
        drawDangerText(body, label, body.controlX(body.font().width(label)), body.y(), onPress);
    }

    /** The same at {@code x}, for text whose top is {@code textY}. */
    static void drawDangerText(SporeConfigScreen<?>.Body body, Component label, int x, int textY, Runnable onPress) {
        int width = body.font().width(label);
        int top = textY - 4;
        boolean hovered = SporeDraw.inside(body.mouseX(), body.mouseY(), x, top, width, SporeTheme.CONTROL_H);
        body.graphics().text(body.font(), hovered ? label.copy().withStyle(s -> s.withUnderlined(true)) : label,
                x, textY, RED, false);
        body.addZone(new Zone(x, top, x + width, top + SporeTheme.CONTROL_H, clicking(onPress),
                CursorTypes.POINTING_HAND));
    }

    /** {@code action} with the click a vanilla button makes, which a drawn button has to play itself. */
    public static Runnable clicking(Runnable action) {
        return () -> {
            Minecraft.getInstance().getSoundManager().play(
                    net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                            net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0f));
            action.run();
        };
    }

    /**
     * A face and name with its text at {@code y}; returns where the name ends. A name is preferred
     * from the tab list, which is current, over the stored one, which was right when it was saved.
     */
    public static int drawFaceAndName(GuiGraphicsExtractor graphics, Font font, UUID id, String stored, int x, int y,
                               int color, boolean owner) {
        String name = stored != null ? stored : (id != null ? id.toString().substring(0, 8) : "?");
        Minecraft mc = Minecraft.getInstance();
        if (id != null && mc.getConnection() != null) {
            PlayerInfo info = mc.getConnection().getPlayerInfo(id);
            if (info != null) {
                name = info.getProfile().name();
            }
        }
        return drawFaceAndLabel(graphics, font, id, name, x, y, color, owner);
    }

    /**
     * A player's face with {@code label} beside it as given -- a nickname, say -- and a crown
     * between them for a group's {@code owner}. Returns its end.
     */
    static int drawFaceAndLabel(GuiGraphicsExtractor graphics, Font font, UUID id, String label, int x, int y,
                                int color, boolean owner) {
        drawFace(graphics, id, x, y);
        int nameX = x + 20;
        if (owner) {
            OwnerIcon.draw(graphics, nameX, y);
            nameX += OwnerIcon.SPACE;
        }
        graphics.text(font, Component.literal(label), nameX, y, color, false);
        return nameX + font.width(label);
    }

    /** A player's face, centred on a switch row's centre line, y + 3.5. */
    static void drawFace(GuiGraphicsExtractor graphics, UUID id, int x, int y) {
        Minecraft mc = Minecraft.getInstance();
        PlayerSkin skin;
        if (id != null) {
            // Fetched from Mojang when the tab list has no entry, so a face shows from the
            // multiplayer screen and for players on other servers too.
            skin = Skins.of(mc, id);
        } else {
            skin = DefaultPlayerSkin.getDefaultSkin();
        }
        PlayerFaceExtractor.extractRenderState(graphics, skin, x, y - 3, 14);
    }
}
