package dev.spog.teamlocator.test;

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
            context.getInput().holdKey(options -> pingKey(MinecraftClient.getInstance()));
            context.waitTicks(2);
            check(context.computeOnClient(client -> PingWheel.INSTANCE.isOpen()),
                    "holding Ping opens the wheel");
            check(context.computeOnClient(client -> PingWheel.INSTANCE.selected() == null),
                    "the wheel opens on the centre");
            context.takeScreenshot("ping-wheel-centre");

            float[] before = context.computeOnClient(client ->
                    new float[] {client.player.getYaw(), client.player.getPitch()});
            context.getInput().moveCursor(4, 200);
            context.waitTicks(3);
            float[] after = context.computeOnClient(client ->
                    new float[] {client.player.getYaw(), client.player.getPitch()});
            check(Arrays.equals(before, after), "the camera stays still while the wheel is open, was "
                    + Arrays.toString(before) + " now " + Arrays.toString(after));
            check(context.computeOnClient(client -> PingWheel.INSTANCE.selected())
                    == PingKind.ESCAPE_TUNNEL, "moving down selects Escape Tunnel");
            context.takeScreenshot("ping-wheel-escape-tunnel");

            context.getInput().moveCursor(0, -400);
            context.waitTicks(3);
            check(context.computeOnClient(client -> PingWheel.INSTANCE.selected()) == PingKind.PING,
                    "moving back up swings round to Ping");

            context.getInput().releaseKey(options -> pingKey(MinecraftClient.getInstance()));
            context.waitTicks(2);
            check(context.computeOnClient(client -> !PingWheel.INSTANCE.isOpen()),
                    "releasing Ping closes the wheel");
            context.getInput().moveCursor(200, 0);
            context.waitTicks(3);
            float turned = context.computeOnClient(client -> client.player.getYaw());
            check(turned != after[0], "the mouse turns the camera again once the wheel is closed");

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
