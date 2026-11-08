package dev.spog.teamlocator.client;

import dev.spog.teamlocator.TeamLocatorConstants;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.resources.Identifier;

/**
 * The kinds of location ping, in the order they sit round the ping wheel, clockwise from the left.
 *
 * <p>{@link #wireId} is what the relay carries. The relay sends any kind it does not know as a
 * plain ping, and a client reads one it does not know the same way, so a kind can be added on
 * either side first.
 */
@Environment(EnvType.CLIENT)
public enum PingKind {
    PING("ping", "relay.ping.kind.ping", "textures/ping.png", 2, 13),
    /**
     * A way out. Goes when it expires, or as soon as someone it was sent to (not its owner) falls
     * 20 or more blocks within the 3x3 chunks around it; see {@link EscapeTunnels}.
     */
    ESCAPE_TUNNEL("escape-tunnel", "relay.ping.kind.escape_tunnel", "textures/escape_tunnel.png", 3, 11);

    public final String wireId;
    public final String labelKey;
    public final Identifier texture;
    /**
     * Where the icon's artwork starts and ends across its 16 pixel wide texture, as offsets from the
     * middle of a marker one unit wide. The labels butt up against these, not against the
     * transparent edge of the texture.
     */
    public final float artLeft;
    public final float artRight;

    PingKind(String wireId, String labelKey, String texture, int firstColumn, int lastColumn) {
        this.wireId = wireId;
        this.labelKey = labelKey;
        this.artLeft = firstColumn / 16.0f - 0.5f;
        this.artRight = (lastColumn + 1) / 16.0f - 0.5f;
        this.texture = Identifier.fromNamespaceAndPath(TeamLocatorConstants.MOD_ID, texture);
    }

    /** The kind with this wire id, or {@link #PING} for null or one this client does not know. */
    public static PingKind fromWire(String wireId) {
        for (PingKind kind : values()) {
            if (kind.wireId.equals(wireId)) {
                return kind;
            }
        }
        return PING;
    }
}
