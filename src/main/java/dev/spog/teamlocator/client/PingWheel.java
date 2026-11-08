package dev.spog.teamlocator.client;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

/**
 * The ping wheel: open while the Ping key is held, with the mouse steering its selection instead of
 * the camera.
 *
 * <p>The selection starts on the centre, which places nothing. Mouse movement pushes a cursor out
 * from the centre, kept within the snap distance; once it reaches that distance the selection
 * jumps to the ping kind in the direction it points. The cursor stays at that edge, so moving on
 * swings it round to the next kind. With centre snapback, bringing the cursor most of the way back
 * selects the centre again.
 *
 * <p>The kinds sit round the wheel in {@link PingKind} order, clockwise from the left, each taking
 * an equal slice: with two, the left half and the right half.
 *
 * <p>Used on the client thread only: the mouse handler and the client tick both run there.
 */
@Environment(EnvType.CLIENT)
public final class PingWheel {
    /** The wheel the game uses. */
    public static final PingWheel INSTANCE = new PingWheel();

    /** Where the first slot sits, in radians clockwise from the top: the left. */
    private static final double FIRST = -Math.PI / 2;
    /**
     * How far back towards the centre, as a fraction of the snap distance, the cursor has to come
     * for centre snapback to select the centre.
     */
    static final double CENTRE_RETURN = 0.35;

    private boolean open;
    private double cursorX;
    private double cursorY;
    private PingKind selected;

    /** Opens the wheel with the centre selected. */
    public void open() {
        open = true;
        cursorX = 0;
        cursorY = 0;
        selected = null;
    }

    /** Whether the wheel is showing, and so has the mouse. */
    public boolean isOpen() {
        return open;
    }

    /** The selected kind, or null while the centre is selected. */
    public PingKind selected() {
        return selected;
    }

    /** Closes the wheel and returns what was selected, or null for the centre. */
    public PingKind close() {
        PingKind result = open ? selected : null;
        open = false;
        selected = null;
        return result;
    }

    /**
     * Mouse movement while the wheel is open, in the units the game reports it in (screen pixels,
     * y down).
     *
     * @param snapDistance how far the mouse has to move from the centre to select a kind
     * @param snapBack     whether coming back near the centre selects the centre again
     */
    public void move(double dx, double dy, double snapDistance, boolean snapBack) {
        if (!open) {
            return;
        }
        cursorX += dx;
        cursorY += dy;
        double length = Math.hypot(cursorX, cursorY);
        if (length < snapDistance) {
            if (snapBack && length < snapDistance * CENTRE_RETURN) {
                selected = null;
            }
            return;
        }
        cursorX *= snapDistance / length;
        cursorY *= snapDistance / length;
        selected = PingKind.values()[nearest(cursorX, cursorY, PingKind.values().length)];
    }

    /**
     * The slot whose slice a direction falls in, for {@code count} slots clockwise from the left.
     * Screen coordinates: y grows downwards.
     */
    public static int nearest(double dx, double dy, int count) {
        double step = 2 * Math.PI / count;
        double angle = Math.atan2(dx, -dy) - FIRST;
        return Math.floorMod((int) Math.round(angle / step), count);
    }

    /** The middle of slot {@code index} of {@code count}, in radians clockwise from the top. */
    public static double angle(int index, int count) {
        return FIRST + 2 * Math.PI * index / count;
    }
}
