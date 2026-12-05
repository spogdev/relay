package dev.spog.teamlocator.test;

import dev.spog.teamlocator.client.PingKind;
import dev.spog.teamlocator.client.PingState;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;

import java.util.UUID;

/**
 * Ping markers drawn in a real world, in front of the player and behind a wall, so every layer a
 * marker uses -- see-through and depth-tested, its icon, ring, label and label background -- is
 * rendered for a few frames.
 */
public class PingRenderGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        if (!Selected.run(PingRenderGameTest.class)) {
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
            world.getServer().runCommand("fill " + (x - 3) + " " + y + " " + (z + 6) + " " + (x + 3) + " "
                    + (y + 4) + " " + (z + 6) + " minecraft:stone");
            context.waitTicks(20);
            context.runOnClient(client -> {
                long now = System.currentTimeMillis();
                // In the open, and behind the wall.
                PingState.put(new PingState.Ping(UUID.randomUUID(), x + 2.5, y + 1, z + 4, World.OVERWORLD.getValue(),
                        0xFF55E05A, now, PingKind.PING));
                PingState.put(new PingState.Ping(UUID.randomUUID(), x + 0.5, y + 1, z + 12, World.OVERWORLD.getValue(),
                        0xFFE05555, now, PingKind.PING));
                PingState.put(new PingState.Ping(UUID.randomUUID(), x - 1.5, y + 1, z + 4, World.OVERWORLD.getValue(),
                        0xFF5599E0, now, PingKind.ESCAPE_TUNNEL));
                // On the crosshair, so its name and distance labels draw too.
                var at8 = client.player.getEyePos().add(client.player.getRotationVector().multiply(5));
                PingState.put(new PingState.Ping(client.player.getUuid(), at8.x, at8.y - 0.65, at8.z,
                        World.OVERWORLD.getValue(), 0xFFE0C055, now, PingKind.PING));
            });
            context.waitTicks(40);
            context.takeScreenshot("ping-render");
            context.runOnClient(client -> PingState.reset());
            System.out.println("PingRenderGameTest ok: pings drew for 40 ticks");
        }
    }
}
