package dev.spog.teamlocator.client.render;

import dev.spog.teamlocator.TeamLocatorConstants;
import dev.spog.teamlocator.client.EscapeTunnels;
import dev.spog.teamlocator.client.PingKind;
import dev.spog.teamlocator.client.PingState;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * For a few seconds after an escape tunnel is placed, lights up the shaft under it in the placer's
 * colour, through walls, so everyone who gets it sees where it goes. Each client finds the shaft in
 * its own world from where the tunnel is; nothing more is sent.
 */
@Environment(EnvType.CLIENT)
public final class TunnelHighlight {
    /** How long the shaft stays lit, the last second of it fading out. */
    public static final long SHOWN_MILLIS = 3000;
    private static final long FADE_MILLIS = 1000;
    /** Plain white, sampled flat, as the route line uses it. */
    private static final Identifier WHITE =
            Identifier.of(TeamLocatorConstants.MOD_ID, "textures/ping_ring.png");
    private static final int FULL_BRIGHT = 0xF000F0;
    private static final int FILL_ALPHA = 70;
    private static final int EDGE_ALPHA = 220;
    private static final double EDGE_WIDTH = 0.03;
    /** Pushed out from the blocks so the faces do not flicker against the shaft's walls. */
    private static final double GROW = 0.002;

    /** Each lit tunnel's shaft, once found; a ping is replaced rather than changed. */
    private static final Map<PingState.Ping, int[]> shafts = new IdentityHashMap<>();

    private TunnelHighlight() {
    }

    /** The shaft lit for this ping right now, as {x, top y, z, bottom y}, or null. For tests. */
    public static int[] lit(PingState.Ping ping) {
        return shafts.get(ping);
    }

    /** Queues the lit shafts among {@code pings}; the caller flushes them before the markers. */
    static void draw(MinecraftClient mc, MatrixStack matrices, VertexConsumerProvider consumers,
                     List<PingState.Ping> pings) {
        long now = System.currentTimeMillis();
        Map<PingState.Ping, int[]> live = new IdentityHashMap<>();
        Vec3d cam = mc.gameRenderer.getCamera().getCameraPos();
        VertexConsumer buffer = null;
        for (PingState.Ping ping : pings) {
            long age = now - ping.placedAtMillis();
            if (ping.kind() != PingKind.ESCAPE_TUNNEL || age < 0 || age >= SHOWN_MILLIS) {
                continue;
            }
            int[] shaft = shafts.get(ping);
            if (shaft == null) {
                // Not found yet, or its chunk was not loaded: cheap enough to look again.
                shaft = EscapeTunnels.shaftAt(mc.world, ping.x(), ping.y(), ping.z());
            }
            if (shaft == null) {
                continue;
            }
            live.put(ping, shaft);
            float fade = Math.min(1f, (SHOWN_MILLIS - age) / (float) FADE_MILLIS);
            if (buffer == null) {
                buffer = consumers.getBuffer(RenderLayers.textSeeThrough(WHITE));
            }
            Vec3d lo = new Vec3d(shaft[0] - GROW, shaft[3] - GROW, shaft[2] - GROW).subtract(cam);
            Vec3d hi = new Vec3d(shaft[0] + 1 + GROW, shaft[1] + 1 + GROW, shaft[2] + 1 + GROW).subtract(cam);
            box(buffer, matrices.peek(), lo, hi, ping.argb() & 0xFFFFFF, fade);
        }
        shafts.clear();
        shafts.putAll(live);
    }

    /** A see-through box: faint faces and bright edges. */
    private static void box(VertexConsumer buffer, MatrixStack.Entry pose, Vec3d lo, Vec3d hi, int rgb,
                            float fade) {
        int fill = Math.round(FILL_ALPHA * fade);
        int edge = Math.round(EDGE_ALPHA * fade);
        Vec3d[] c = {
                new Vec3d(lo.x, lo.y, lo.z), new Vec3d(hi.x, lo.y, lo.z),
                new Vec3d(hi.x, lo.y, hi.z), new Vec3d(lo.x, lo.y, hi.z),
                new Vec3d(lo.x, hi.y, lo.z), new Vec3d(hi.x, hi.y, lo.z),
                new Vec3d(hi.x, hi.y, hi.z), new Vec3d(lo.x, hi.y, hi.z),
        };
        int[][] faces = {{0, 1, 2, 3}, {4, 7, 6, 5}, {0, 4, 5, 1}, {1, 5, 6, 2}, {2, 6, 7, 3}, {3, 7, 4, 0}};
        for (int[] f : faces) {
            quad(buffer, pose, c[f[0]], c[f[1]], c[f[2]], c[f[3]], rgb, fill);
        }
        int[][] edges = {{0, 1}, {1, 2}, {2, 3}, {3, 0}, {4, 5}, {5, 6}, {6, 7}, {7, 4},
                {0, 4}, {1, 5}, {2, 6}, {3, 7}};
        for (int[] e : edges) {
            line(buffer, pose, c[e[0]], c[e[1]], rgb, edge);
        }
    }

    /** A thin strip from one point to another, turned to face the camera along its length. */
    private static void line(VertexConsumer buffer, MatrixStack.Entry pose, Vec3d a, Vec3d b, int rgb,
                             int alpha) {
        Vec3d side = b.subtract(a).crossProduct(a.add(b).multiply(0.5));
        double len = side.length();
        if (len < 1.0e-6) {
            return;
        }
        side = side.multiply(EDGE_WIDTH / len);
        quad(buffer, pose, a.add(side), a.subtract(side), b.subtract(side), b.add(side), rgb, alpha);
    }

    /** A quad seen from both sides. */
    private static void quad(VertexConsumer buffer, MatrixStack.Entry pose, Vec3d a, Vec3d b, Vec3d c, Vec3d d,
                             int rgb, int alpha) {
        vertex(buffer, pose, a, rgb, alpha);
        vertex(buffer, pose, b, rgb, alpha);
        vertex(buffer, pose, c, rgb, alpha);
        vertex(buffer, pose, d, rgb, alpha);
        vertex(buffer, pose, d, rgb, alpha);
        vertex(buffer, pose, c, rgb, alpha);
        vertex(buffer, pose, b, rgb, alpha);
        vertex(buffer, pose, a, rgb, alpha);
    }

    private static void vertex(VertexConsumer buffer, MatrixStack.Entry pose, Vec3d p, int rgb, int alpha) {
        buffer.vertex(pose, (float) p.x, (float) p.y, (float) p.z)
                .color((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF, alpha)
                .texture(0.5f, 0.5f)
                .light(FULL_BRIGHT)
                .normal(pose, 0.0f, 1.0f, 0.0f);
    }
}
