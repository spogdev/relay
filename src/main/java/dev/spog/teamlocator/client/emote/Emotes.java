package dev.spog.teamlocator.client.emote;

import dev.spog.teamlocator.client.emote.EmoteAnimation.ArmPose;
import dev.spog.teamlocator.client.emote.EmoteAnimation.BodyPose;
import dev.spog.teamlocator.client.emote.EmoteAnimation.Keyframe;
import dev.spog.teamlocator.client.emote.EmoteAnimation.LegPose;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

import java.util.List;

/**
 * The built-in emotes.
 *
 * <p>{@link #DANCE} is hand-authored from a reference video sampled at 2 fps through the routine's
 * clearest stretch. It is an interpretation, not a transcription: the source is a human body with a
 * spine, knees and hands, and the player model has a rigid trunk, hingeless legs and no fingers. The
 * aim is that someone who has seen the original recognises it.
 *
 * <p><b>An earlier pass got this wrong</b> by sampling the video roughly every 1.4 seconds and
 * filling the gaps with plausible-looking poses — arms thrown out to the sides, hands overhead,
 * alternating forward punches. Sampling densely showed the routine is actually low and compact:
 * elbows stay near the ribs and most of the energy is in the bounce, not the arms.
 */
@Environment(EnvType.CLIENT)
public final class Emotes {
    private Emotes() {
    }

    /** Arms hanging at rest, so a loop can start and end somewhere neutral. */
    private static final ArmPose REST = new ArmPose(0.0f, 0.0f, 0.0f, 0.0f);

    /**
     * The bounce, as a pair of alternating stances.
     *
     * <p>The dancers are never still: they sink onto a bent knee and rise again on every beat, with
     * the weight passing between feet. The model cannot bend a knee, so the sink is carried by
     * {@code bobY} and the weight shift by the hips swinging opposite ways. Together they read as a
     * step even though no joint is doing what a knee would.
     */
    private static final float SINK = 1.2f;
    private static final float RISE = 0.2f;

    private static BodyPose down(float leanZ, float yaw) {
        return new BodyPose(-6.0f, leanZ, yaw, SINK);
    }

    private static BodyPose up(float leanZ, float yaw) {
        return new BodyPose(-3.0f, leanZ, yaw, RISE);
    }

    /**
     * The routine, about 4 seconds, in the four phases the reference actually cycles through: a low
     * forearm groove, a raised open palm, hands clasped at the chin, and arms out to the sides. The
     * bounce runs underneath all of them.
     *
     * <p>Beats are 500ms, the pulse the dancers step on in the source. Phases get two beats each so
     * a shape is held long enough to read before the next one starts.
     *
     * <p>Every arm pose is authored for the shape it wants and then passed through
     * {@link ArmCollision}, which pulls it clear of the torso if it would clip. That is why poses
     * like the clasp can be written at the angle that looks right rather than the angle that happens
     * to miss the body box.
     */
    public static final EmoteAnimation DANCE = new EmoteAnimation(List.of(
            // Open neutral, so entering the emote from a standing pose is not a jump.
            new Keyframe(0L, REST, REST,
                    LegPose.REST, LegPose.REST, BodyPose.REST),

            // --- Phase 1: the low groove. Elbows pinned near the ribs, forearms held across the
            // lower chest, swaying with the bounce. This is the routine's home shape and where it
            // spends most of its time.
            new Keyframe(500L,
                    new ArmPose(-62.0f, 12.0f, 8.0f, 78.0f),
                    new ArmPose(-62.0f, -12.0f, -8.0f, 78.0f),
                    new LegPose(-8.0f, 2.0f), new LegPose(6.0f, -2.0f),
                    down(4.0f, 6.0f)),
            new Keyframe(1000L,
                    new ArmPose(-58.0f, -10.0f, 10.0f, 82.0f),
                    new ArmPose(-58.0f, 10.0f, -10.0f, 82.0f),
                    new LegPose(6.0f, -2.0f), new LegPose(-8.0f, 2.0f),
                    up(-4.0f, -6.0f)),

            // --- Phase 2: the raised open palm. Right arm up, forearm vertical beside the head,
            // palm forward; the left stays down in the groove. The elbow is near square, which is
            // what makes the forearm read as vertical rather than as a wave.
            new Keyframe(1500L,
                    new ArmPose(-20.0f, 0.0f, 32.0f, 96.0f),
                    new ArmPose(-58.0f, 10.0f, -10.0f, 80.0f),
                    new LegPose(-6.0f, 2.0f), new LegPose(5.0f, -2.0f),
                    down(5.0f, 8.0f)),
            new Keyframe(2000L,
                    new ArmPose(-16.0f, 0.0f, 36.0f, 100.0f),
                    new ArmPose(-56.0f, 8.0f, -10.0f, 78.0f),
                    new LegPose(5.0f, -2.0f), new LegPose(-6.0f, 2.0f),
                    up(3.0f, 5.0f)),

            // --- Phase 3: hands clasped at the chin, elbows tucked hard in to the body. On a human
            // the forearms meet at the centreline; here they are angled toward it and the collision
            // clamp decides how close they actually get.
            new Keyframe(2500L,
                    new ArmPose(-72.0f, 20.0f, 10.0f, 104.0f),
                    new ArmPose(-72.0f, -20.0f, -10.0f, 104.0f),
                    new LegPose(-10.0f, 3.0f), new LegPose(7.0f, -3.0f),
                    down(0.0f, 0.0f)),
            new Keyframe(3000L,
                    new ArmPose(-74.0f, 18.0f, 10.0f, 106.0f),
                    new ArmPose(-74.0f, -18.0f, -10.0f, 106.0f),
                    new LegPose(7.0f, -3.0f), new LegPose(-10.0f, 3.0f),
                    up(0.0f, 0.0f)),

            // --- Phase 4: arms out to the sides at shoulder height, elbows soft. The one big shape
            // in the routine, and the release after the tucked-in clasp.
            new Keyframe(3500L,
                    new ArmPose(-8.0f, 0.0f, 74.0f, 16.0f),
                    new ArmPose(-8.0f, 0.0f, -74.0f, 16.0f),
                    new LegPose(-5.0f, 4.0f), new LegPose(5.0f, -4.0f),
                    down(0.0f, 0.0f)),

            // Settle back to neutral so the wrap to frame 0 is seamless.
            new Keyframe(4000L, REST, REST,
                    LegPose.REST, LegPose.REST, BodyPose.REST)));
}
