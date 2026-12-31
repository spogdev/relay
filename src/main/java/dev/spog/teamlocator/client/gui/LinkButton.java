package dev.spog.teamlocator.client.gui;

import dev.spog.spore.ui.theme.SporeDraw;
import dev.spog.spore.ui.theme.SporeTheme;
import dev.spog.teamlocator.TeamLocatorConstants;
import dev.spog.teamlocator.client.RelayLang;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.narration.NarrationMessageBuilder;
import net.minecraft.client.gui.widget.PressableWidget;
import net.minecraft.client.input.AbstractInput;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;

import java.net.URI;
import java.util.function.Consumer;

/**
 * A square button beside Done, a site's logo on it, which opens that site in the player's browser.
 * Its message names what it does, for the narrator and for the screen to pin above it.
 */
@Environment(EnvType.CLIENT)
public final class LinkButton extends PressableWidget {
    static final int SIZE = 20;
    private static final int LOGO = 16;
    private static final int TEXTURE = 32;

    /** How a link is opened; the client gametest puts its own here rather than start a browser. */
    public static Consumer<URI> opener = uri -> Util.getOperatingSystem().open(uri);

    private final Identifier logo;
    private final URI link;

    LinkButton(int x, int y, String name, String url) {
        super(x, y, SIZE, SIZE, (Text) RelayLang.text("relay.link." + name));
        this.logo = Identifier.of(TeamLocatorConstants.MOD_ID, "textures/" + name + ".png");
        this.link = URI.create(url);
    }

    @Override
    public void onPress(AbstractInput input) {
        opener.accept(link);
    }

    @Override
    protected void drawIcon(DrawContext graphics, int mouseX, int mouseY, float delta) {
        boolean lit = isHovered() || isFocused() && MinecraftClient.getInstance().getNavigationType().isKeyboard();
        SporeDraw.roundedPanel(graphics, getX(), getY(), getX() + SIZE, getY() + SIZE, SporeTheme.CONTROL_RADIUS,
                lit ? SporeTheme.BUTTON_FILL_HOVER : SporeTheme.BUTTON_FILL,
                lit ? SporeTheme.CONTROL_BORDER_ACTIVE : SporeTheme.CONTROL_BORDER);
        graphics.drawTexture(RenderPipelines.GUI_TEXTURED, logo, getX() + (SIZE - LOGO) / 2,
                getY() + (SIZE - LOGO) / 2, 0, 0, LOGO, LOGO, TEXTURE, TEXTURE, TEXTURE, TEXTURE);
    }

    @Override
    protected void appendClickableNarrations(NarrationMessageBuilder builder) {
        appendDefaultNarrations(builder);
    }
}
