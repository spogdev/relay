package dev.spog.teamlocator.test;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.OptionInstance;
import net.minecraft.sounds.SoundSource;

/**
 * Keeps the master volume at nothing in every test window, so a test run makes no noise. Seen to every
 * tick, from before the title screen can start its music: the gametest runner puts the options back
 * to their defaults between tests.
 */
public final class QuietTestWindows implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            OptionInstance<Double> master = client.options.getSoundSourceOptionInstance(SoundSource.MASTER);
            if (master.get() != 0.0) {
                master.set(0.0);
            }
        });
    }
}
