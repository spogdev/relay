package dev.spog.teamlocator.test;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.option.SimpleOption;
import net.minecraft.sound.SoundCategory;

/**
 * Keeps the master volume at nothing in every test window, so a test run makes no noise. Seen to every
 * tick, from before the title screen can start its music: the gametest runner puts the options back
 * to their defaults between tests.
 */
public final class QuietTestWindows implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            SimpleOption<Double> master = client.options.getSoundVolumeOption(SoundCategory.MASTER);
            if (master.getValue() != 0.0) {
                master.setValue(0.0);
            }
        });
    }
}
