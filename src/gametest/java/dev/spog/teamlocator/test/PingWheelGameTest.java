package dev.spog.teamlocator.test;

import dev.spog.teamlocator.client.EscapeTunnels;
import dev.spog.teamlocator.client.PingKind;
import dev.spog.teamlocator.client.PingState;
import dev.spog.teamlocator.client.PingWheel;
import dev.spog.teamlocator.client.TeamLocatorClient;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

import java.util.Arrays;
import java.util.UUID;

/**
 * The ping wheel and escape tunnels in a real world.
 *
 * <p>Holds the Ping key and checks the wheel opens on the centre, that moving the mouse steers it
 * and leaves the camera where it was, and that releasing closes it. Pinging itself needs the relay,
 * which a test world has no account for, so placing is left to the unit tests and the relay's.
 *
 * <p>Then drops the player 30 blocks beside a teammate's escape tunnel, their own, and one too far
 * away, and checks only the teammate's nearby tunnel goes; and a shorter drop uses up none.
 */
public class PingWheelGameTest implements FabricClientGameTest {
    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final UUID JEB = UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!Selected.run(PingWheelGameTest.class)) {
            return;
        }
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            context.waitTicks(20);
            world.getServer().runCommand("gamemode creative @a");
            int[] at = context.computeOnClient(client -> new int[] {
                    MathHelper.floor(client.player.getX()),
                    MathHelper.floor(client.player.getY() + 0.01),
                    MathHelper.floor(client.player.getZ())});
            int x = at[0];
            int y = at[1];
            int z = at[2];
            world.getServer().runCommand("tp @a " + x + " " + y + " " + z + " 0 10");
            context.waitTicks(5);

            // The key is unbound by default; give it one for the test.
            context.runOnClient(client -> {
                pingKey(client).setBoundKey(InputUtil.Type.KEYSYM.createFromCode(GLFW.GLFW_KEY_V));
                KeyBinding.updateKeysByCode();
            });

            check(context.computeOnClient(client -> !PingWheel.INSTANCE.isOpen()),
                    "the wheel starts closed");
            // The game drops the first mouse move after it takes the mouse, so move twice; the
            // second shows the mouse turns the camera while the wheel is closed.
            float startYaw = context.computeOnClient(client -> client.player.getYaw());
            context.getInput().moveCursor(30, 0);
            context.waitTicks(2);
            context.getInput().moveCursor(30, 0);
            context.waitTicks(2);
            check(context.computeOnClient(client -> client.player.getYaw()) != startYaw,
                    "the mouse turns the camera while the wheel is closed");

            // Off by default: holding Ping opens nothing.
            check(context.computeOnClient(client -> !TeamLocatorClient.CONFIG.pingWheelEnabled),
                    "the ping wheel is off by default");
            context.getInput().holdKey(options -> pingKey(MinecraftClient.getInstance()));
            context.waitTicks(3);
            check(context.computeOnClient(client -> !PingWheel.INSTANCE.isOpen()),
                    "with the wheel off, holding Ping opens no wheel");
            context.getInput().releaseKey(options -> pingKey(MinecraftClient.getInstance()));
            context.waitTicks(2);
            context.runOnClient(client -> TeamLocatorClient.CONFIG.pingWheelEnabled = true);

            context.getInput().holdKey(options -> pingKey(MinecraftClient.getInstance()));
            context.waitTicks(2);
            check(context.computeOnClient(client -> PingWheel.INSTANCE.isOpen()),
                    "holding Ping opens the wheel");
            check(context.computeOnClient(client -> PingWheel.INSTANCE.selected() == null),
                    "the wheel opens on the centre");
            context.takeScreenshot("ping-wheel-centre");

            float[] before = context.computeOnClient(client ->
                    new float[] {client.player.getYaw(), client.player.getPitch()});
            context.getInput().moveCursor(200, 4);
            context.waitTicks(3);
            float[] after = context.computeOnClient(client ->
                    new float[] {client.player.getYaw(), client.player.getPitch()});
            check(Arrays.equals(before, after), "the camera stays still while the wheel is open, was "
                    + Arrays.toString(before) + " now " + Arrays.toString(after));
            check(context.computeOnClient(client -> PingWheel.INSTANCE.selected())
                    == PingKind.ESCAPE_TUNNEL, "moving right selects Escape Tunnel");
            context.takeScreenshot("ping-wheel-escape-tunnel");

            context.getInput().moveCursor(-400, 0);
            context.waitTicks(3);
            check(context.computeOnClient(client -> PingWheel.INSTANCE.selected()) == PingKind.PING,
                    "moving left swings across to Ping");
            context.takeScreenshot("ping-wheel-ping");

            // Most of the way back to the middle selects the centre again.
            int snap = context.computeOnClient(client -> TeamLocatorClient.CONFIG.pingWheelSnapDistance);
            context.getInput().moveCursor(snap * 0.8, 0);
            context.waitTicks(3);
            check(context.computeOnClient(client -> PingWheel.INSTANCE.selected() == null),
                    "coming back to the middle snaps back to the centre");

            context.getInput().releaseKey(options -> pingKey(MinecraftClient.getInstance()));
            context.waitTicks(2);
            check(context.computeOnClient(client -> !PingWheel.INSTANCE.isOpen()),
                    "releasing Ping closes the wheel");
            context.getInput().moveCursor(200, 0);
            context.waitTicks(3);
            float turned = context.computeOnClient(client -> client.player.getYaw());
            check(turned != after[0], "the mouse turns the camera again once the wheel is closed");

            // Sneaking closes it, and it stays shut until Ping is let go.
            context.getInput().holdKey(options -> pingKey(MinecraftClient.getInstance()));
            context.waitTicks(2);
            context.getInput().moveCursor(-200, 0);
            context.waitTicks(2);
            check(context.computeOnClient(client -> PingWheel.INSTANCE.isOpen()), "the wheel is open again");
            context.getInput().holdKey(options -> options.sneakKey);
            context.waitTicks(3);
            check(context.computeOnClient(client -> !PingWheel.INSTANCE.isOpen()), "sneaking closes the wheel");
            context.getInput().releaseKey(options -> options.sneakKey);
            context.waitTicks(3);
            check(context.computeOnClient(client -> !PingWheel.INSTANCE.isOpen()),
                    "it stays shut while Ping is still held");
            context.getInput().releaseKey(options -> pingKey(MinecraftClient.getInstance()));
            context.waitTicks(2);

            // Tunnel snapping: a 1x1 shaft 25 deep down a stone pillar beside the player.
            int px = x + 8;
            world.getServer().runCommand("fill " + (px - 1) + " " + (y + 4) + " " + (z - 1) + " "
                    + (px + 1) + " " + (y + 29) + " " + (z + 1) + " minecraft:stone");
            world.getServer().runCommand("fill " + px + " " + (y + 5) + " " + z + " "
                    + px + " " + (y + 29) + " " + z + " minecraft:air");
            context.waitTicks(3);
            String snapped = context.computeOnClient(client -> String.valueOf(EscapeTunnels.snap(client.world,
                    new net.minecraft.util.math.BlockPos(px + 1, y + 29, z), 20, 5)));
            check(snapped.equals(new net.minecraft.util.math.Vec3d(px + 0.5, y + 30, z + 0.5).toString()),
                    "a tunnel aimed beside the shaft snaps onto the block above it, got " + snapped);
            String tooDeep = context.computeOnClient(client -> String.valueOf(EscapeTunnels.snap(client.world,
                    new net.minecraft.util.math.BlockPos(px + 1, y + 29, z), 30, 5)));
            check(tooDeep.equals("null"), "a shaft shallower than needed is not snapped to, got " + tooDeep);
            String fromBottom = context.computeOnClient(client -> String.valueOf(EscapeTunnels.snap(client.world,
                    new net.minecraft.util.math.BlockPos(px + 2, y + 6, z), 20, 5)));
            check(fromBottom.equals(snapped), "aimed near the bottom of the shaft, it snaps to the top, got "
                    + fromBottom);
            // A teammate's tunnel on top of it lights the shaft up for a few seconds.
            world.getServer().runCommand("tp @a " + (x + 0.5) + " " + y + " " + (z + 0.5) + " -90 -30");
            context.waitTicks(3);
            context.runOnClient(client -> PingState.put(new PingState.Ping(NOTCH, px + 0.5, y + 30,
                    z + 0.5, client.world.getRegistryKey().getValue(), 0xFF40C0FF, System.currentTimeMillis(), PingKind.ESCAPE_TUNNEL)));
            context.waitTicks(5);
            String lit = context.computeOnClient(client -> java.util.Arrays.toString(
                    dev.spog.teamlocator.client.render.TunnelHighlight.lit(PingState.get(NOTCH))));
            check(lit.equals(java.util.Arrays.toString(new int[] {px, y + 29, z, y + 5})),
                    "a new escape tunnel lights up the shaft under it, got " + lit);
            context.takeScreenshot("escape-tunnel-shaft-lit");
            context.waitTicks(70);
            String out = context.computeOnClient(client -> java.util.Arrays.toString(
                    dev.spog.teamlocator.client.render.TunnelHighlight.lit(PingState.get(NOTCH))));
            check(out.equals("null"), "after a few seconds the shaft is no longer lit, got " + out);
            context.runOnClient(client -> PingState.remove(NOTCH));
            // A second, shorter shaft with water at the bottom, as near: it wins over the dry one.
            world.getServer().runCommand("fill " + (px + 3) + " " + (y + 4) + " " + (z - 1) + " "
                    + (px + 5) + " " + (y + 29) + " " + (z + 1) + " minecraft:stone");
            world.getServer().runCommand("fill " + (px + 4) + " " + (y + 8) + " " + z + " "
                    + (px + 4) + " " + (y + 29) + " " + z + " minecraft:air");
            world.getServer().runCommand("setblock " + (px + 4) + " " + (y + 7) + " " + z + " minecraft:water");
            context.waitTicks(3);
            String wet = context.computeOnClient(client -> String.valueOf(EscapeTunnels.snap(client.world,
                    new net.minecraft.util.math.BlockPos(px + 2, y + 29, z), 20, 5)));
            check(wet.equals(new net.minecraft.util.math.Vec3d(px + 4.5, y + 30, z + 0.5).toString()),
                    "between a deeper dry shaft and one with water at the bottom, it snaps to the wet one, got "
                    + wet);
            world.getServer().runCommand("fill " + (px + 3) + " " + (y + 4) + " " + (z - 1) + " "
                    + (px + 5) + " " + (y + 29) + " " + (z + 1) + " minecraft:air");
            world.getServer().runCommand("fill " + (px - 1) + " " + (y + 4) + " " + (z - 1) + " "
                    + (px + 1) + " " + (y + 29) + " " + (z + 1) + " minecraft:air");

            // Escape tunnels: a teammate's beside the drop, the player's own, and one three chunks off.
            int dropX = x + 4;
            int dropZ = z + 4;
            world.getServer().runCommand("fill " + (dropX - 2) + " " + (y - 1) + " " + (dropZ - 2) + " "
                    + (dropX + 2) + " " + (y + 40) + " " + (dropZ + 2) + " minecraft:air");
            world.getServer().runCommand("fill " + (dropX - 2) + " " + (y - 1) + " " + (dropZ - 2) + " "
                    + (dropX + 2) + " " + (y - 1) + " " + (dropZ + 2) + " minecraft:stone");
            putTunnels(context, x, y, z, dropX, dropZ);

            // Ten blocks is not far enough.
            world.getServer().runCommand("tp @a " + (dropX + 0.5) + " " + (y + 10) + " " + (dropZ + 0.5)
                    + " 0 60");
            waitForGround(context);
            check(context.computeOnClient(client -> PingState.has(NOTCH)),
                    "a ten block drop leaves the tunnel");

            world.getServer().runCommand("tp @a " + (dropX + 0.5) + " " + (y + 30) + " " + (dropZ + 0.5)
                    + " 0 60");
            context.takeScreenshot("escape-tunnel-before-drop");
            waitForGround(context);
            check(context.computeOnClient(client -> !PingState.has(NOTCH)),
                    "a thirty block drop beside a teammate's tunnel uses it up");
            check(context.computeOnClient(client -> PingState.has(client.getSession().getUuidOrNull())),
                    "the player's own tunnel stays");
            check(context.computeOnClient(client -> PingState.has(JEB)),
                    "a tunnel three chunks away stays");

            // A teammate's tunnel straight ahead, under the crosshair, so its labels show.
            world.getServer().runCommand("tp @a " + (x + 0.5) + " " + y + " " + (z + 0.5) + " 0 0");
            context.waitTicks(5);
            context.runOnClient(client -> PingState.put(new PingState.Ping(NOTCH, x + 0.5,
                    client.player.getEyeY() - 0.65, z + 6.5, client.world.getRegistryKey().getValue(),
                    0xFF40C0FF, System.currentTimeMillis(), PingKind.ESCAPE_TUNNEL)));
            context.waitTicks(5);
            context.takeScreenshot("escape-tunnel-labels");
        }
    }

    private static void putTunnels(ClientGameTestContext context, int x, int y, int z,
                                   int dropX, int dropZ) {
        context.runOnClient(client -> {
            var dimension = client.world.getRegistryKey().getValue();
            long now = System.currentTimeMillis();
            TeamLocatorClient.CONFIG.pingDisplaySeconds = 600;
            PingState.put(new PingState.Ping(NOTCH, dropX + 0.5, y, dropZ + 0.5, dimension,
                    0xFF40C0FF, now, PingKind.ESCAPE_TUNNEL));
            PingState.put(new PingState.Ping(client.getSession().getUuidOrNull(), dropX + 1.5, y,
                    dropZ + 0.5, dimension, 0xFFFFC040, now, PingKind.ESCAPE_TUNNEL));
            PingState.put(new PingState.Ping(JEB, dropX + 48.5, y, dropZ + 0.5, dimension,
                    0xFFFF4040, now, PingKind.ESCAPE_TUNNEL));
        });
    }

    /** Waits for the player to land, a few ticks at a time. */
    private static void waitForGround(ClientGameTestContext context) {
        context.waitTicks(3);
        for (int i = 0; i < 100; i++) {
            if (context.computeOnClient(client -> client.player.isOnGround())) {
                break;
            }
            context.waitTicks(1);
        }
        context.waitTicks(2);
    }

    private static KeyBinding pingKey(MinecraftClient client) {
        for (KeyBinding key : client.options.allKeys) {
            if (key.getId().equals("key.relay.map_ping")) {
                return key;
            }
        }
        throw new AssertionError("no Ping key");
    }

    private static void check(boolean ok, String what) {
        System.out.println("PingWheelGameTest " + (ok ? "ok: " : "FAILED: ") + what);
        if (!ok) {
            throw new AssertionError(what);
        }
    }
}
