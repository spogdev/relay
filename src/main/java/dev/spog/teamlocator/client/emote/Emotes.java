package dev.spog.teamlocator.client.emote;

import dev.spog.teamlocator.client.emote.EmoteAnimation.ArmPose;
import dev.spog.teamlocator.client.emote.EmoteAnimation.Keyframe;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

import java.util.List;

/**
 * The built-in emotes.
 *
 * <p>{@link #DANCE} is hand-authored from a reference video, so it is an approximation rather than a
 * reproduction: the poses were read off frames roughly 1.4s apart, which captures the shapes the
 * routine hits but not the easing between them, and the original leans on hands and fingers that a
 * player model does not have. It aims to be recognisable, not faithful.
 */
@Environment(EnvType.CLIENT)
public final class Emotes {
    private Emotes() {
    }

    /** Arms hanging at rest, so a loop can start and end somewhere neutral. */
    private static final ArmPose REST = new ArmPose(0.0f, 0.0f, 0.0f, 0.0f);

    /**
     * A short looping routine built from the clearest repeated shapes in the reference: arms out to
     * the sides, forearms crossed at the chest, both arms up with elbows bent, and alternating
     * forward punches. Roughly 3.2s, which loops without obviously repeating.
     *
     * <p>Beat spacing is even because the source is beat-locked and the sampled frames were too far
     * apart to recover the real accents — an even loop reads as deliberate, whereas guessed-wrong
     * accents read as broken.
     */
    public static final EmoteAnimation DANCE = new EmoteAnimation(List.of(
            // Start neutral so the transition in from a standing pose is not a jump.
            new Keyframe(0L, REST, REST),

            // Arms straight out to the sides, shoulders level. shoulderZ swings the arm away from
            // the torso; the sign is opposite per side because +Z lifts the right arm and drops the
            // left one.
            new Keyframe(400L,
                    new ArmPose(0.0f, 0.0f, -75.0f, 0.0f),
                    new ArmPose(0.0f, 0.0f, 75.0f, 0.0f)),

            // Forearms crossed in an X at the chest: shoulders in and slightly forward, elbows
            // folded hard so the forearms meet in front.
            new Keyframe(800L,
                    new ArmPose(-55.0f, 25.0f, 20.0f, 95.0f),
                    new ArmPose(-55.0f, -25.0f, -20.0f, 95.0f)),

            // Both arms up, elbows bent, hands beside the head.
            new Keyframe(1200L,
                    new ArmPose(-10.0f, 0.0f, -110.0f, 85.0f),
                    new ArmPose(-10.0f, 0.0f, 110.0f, 85.0f)),

            // Right arm punches forward, left tucks in to the chest.
            new Keyframe(1600L,
                    new ArmPose(-90.0f, 0.0f, 0.0f, 10.0f),
                    new ArmPose(-40.0f, -20.0f, -15.0f, 100.0f)),

            // Mirror: left punches, right tucks.
            new Keyframe(2000L,
                    new ArmPose(-40.0f, 20.0f, 15.0f, 100.0f),
                    new ArmPose(-90.0f, 0.0f, 0.0f, 10.0f)),

            // Back to the crossed X, which is the routine's signature shape.
            new Keyframe(2400L,
                    new ArmPose(-55.0f, 25.0f, 20.0f, 95.0f),
                    new ArmPose(-55.0f, -25.0f, -20.0f, 95.0f)),

            // Arms low and forward, elbows softly bent -- the "wrists flicked down" beat.
            new Keyframe(2800L,
                    new ArmPose(-35.0f, 10.0f, -15.0f, 45.0f),
                    new ArmPose(-35.0f, -10.0f, 15.0f, 45.0f)),

            // Close on the same pose the loop opens with, so the wrap is seamless.
            new Keyframe(3200L, REST, REST)));
}
