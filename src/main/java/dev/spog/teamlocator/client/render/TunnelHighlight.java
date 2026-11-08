package dev.spog.teamlocator.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.spog.teamlocator.TeamLocatorConstants;
import dev.spog.teamlocator.client.EscapeTunnels;
import dev.spog.teamlocator.client.PingKind;
import dev.spog.teamlocator.client.PingState;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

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
            Identifier.fromNamespaceAndPath(TeamLocatorConstants.MOD_ID, "textures/ping_ring.png");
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

    /** Draws the lit shafts among {@code pings} and flushes them, before the markers go on top. */
    static void draw(Minecraft mc, PoseStack matrices, MultiBufferSource.BufferSource consumers,
                     List<PingState.Ping> pings) {
        long now = System.currentTimeMillis();
        Map<PingState.Ping, int[]> live = new IdentityHashMap<>();
        Vec3 cam = mc.gameRenderer.getMainCamera().position();
        VertexConsumer buffer = null;
        for (PingState.Ping ping : pings) {
            long age = now - ping.placedAtMillis();
            if (ping.kind() != PingKind.ESCAPE_TUNNEL || age < 0 || age >= SHOWN_MILLIS) {
                continue;
            }
            int[] shaft = shafts.get(ping);
            if (shaft == null) {
                // Not found yet, or its chunk was not loaded: cheap enough to look again.
                shaft = EscapeTunnels.shaftAt(mc.level, ping.x(), ping.y(), ping.z());
            }
            if (shaft == null) {
                continue;
            }
            live.put(ping, shaft);
            float fade = Math.min(1f, (SHOWN_MILLIS - age) / (float) FADE_MILLIS);
            if (buffer == null) {
                buffer = consumers.getBuffer(RenderTypes.textSeeThrough(WHITE));
            }
            Vec3 lo = new Vec3(shaft[0] - GROW, shaft[3] - GROW, shaft[2] - GROW).subtract(cam);
            Vec3 hi = new Vec3(shaft[0] + 1 + GROW, shaft[1] + 1 + GROW, shaft[2] + 1 + GROW).subtract(cam);
            box(buffer, matrices.last(), lo, hi, ping.argb() & 0xFFFFFF, fade);
        }
        shafts.clear();
        shafts.putAll(live);
        if (buffer != null) {
            consumers.endBatch(RenderTypes.textSeeThrough(WHITE));
        }
    }

    /** A see-through box: faint faces and bright edges. */
    private static void box(VertexConsumer buffer, PoseStack.Pose pose, Vec3 lo, Vec3 hi, int rgb,
                            float fade) {
        int fill = Math.round(FILL_ALPHA * fade);
        int edge = Math.round(EDGE_ALPHA * fade);
        Vec3[] c = {
                new Vec3(lo.x, lo.y, lo.z), new Vec3(hi.x, lo.y, lo.z),
                new Vec3(hi.x, lo.y, hi.z), new Vec3(lo.x, lo.y, hi.z),
                new Vec3(lo.x, hi.y, lo.z), new Vec3(hi.x, hi.y, lo.z),
                new Vec3(hi.x, hi.y, hi.z), new Vec3(lo.x, hi.y, hi.z),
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
    private static void line(VertexConsumer buffer, PoseStack.Pose pose, Vec3 a, Vec3 b, int rgb,
                             int alpha) {
        Vec3 side = b.subtract(a).cross(a.add(b).scale(0.5));
        double len = side.length();
        if (len < 1.0e-6) {
            return;
        }
        side = side.scale(EDGE_WIDTH / len);
        quad(buffer, pose, a.add(side), a.subtract(side), b.subtract(side), b.add(side), rgb, alpha);
    }

    /** A quad seen from both sides. */
    private static void quad(VertexConsumer buffer, PoseStack.Pose pose, Vec3 a, Vec3 b, Vec3 c, Vec3 d,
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

    private static void vertex(VertexConsumer buffer, PoseStack.Pose pose, Vec3 p, int rgb, int alpha) {
        buffer.addVertex(pose, (float) p.x, (float) p.y, (float) p.z)
                .setColor((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF, alpha)
                .setUv(0.5f, 0.5f)
                .setLight(FULL_BRIGHT)
                .setNormal(pose, 0.0f, 1.0f, 0.0f);
    }
}
