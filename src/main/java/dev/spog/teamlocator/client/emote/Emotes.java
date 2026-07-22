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
     * The routine, eight seconds over six phases: a low forearm groove, a raised open palm, hands
     * clasped at the chin, forearms up in a guard, arms flung wide, and a crossed-arm X at the
     * chest. The bounce runs underneath all of them.
     *
     * <p>Beats are 500ms, the pulse the dancers step on in the source. Most phases get two beats so
     * a shape is held long enough to read; the two widest shapes get one each, because in the
     * reference they are hit and released rather than held.
     *
     * <p>Length is deliberate. A four-second version read as obviously repetitive — the eye catches
     * a loop that short and stops seeing a dance. Eight seconds with six distinct shapes is long
     * enough that the repeat stops announcing itself.
     *
     * <p>Every arm pose is authored for the shape it wants and then passed through
     * {@link ArmCollision}, which pulls it clear of the torso if it would clip. That is why poses
     * like the clasp and the X can be written at the angle that looks right rather than the angle
     * that happens to miss the body box.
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

            // --- Phase 4: the guard. Both forearms up in front of the shoulders, fists near the
            // collarbone, elbows down and close — the shape the dancers hold through the middle of
            // the routine while the legs do the work.
            new Keyframe(3500L,
                    new ArmPose(-46.0f, 14.0f, 14.0f, 118.0f),
                    new ArmPose(-46.0f, -14.0f, -14.0f, 118.0f),
                    new LegPose(-12.0f, 3.0f), new LegPose(8.0f, -3.0f),
                    down(6.0f, 10.0f)),
            new Keyframe(4000L,
                    new ArmPose(-50.0f, -12.0f, 16.0f, 114.0f),
                    new ArmPose(-50.0f, 12.0f, -16.0f, 114.0f),
                    new LegPose(8.0f, -3.0f), new LegPose(-12.0f, 3.0f),
                    up(-6.0f, -10.0f)),

            // --- Phase 5: arms flung wide, nearly straight, at shoulder height. One beat only: in
            // the source this is a hit, not a hold, and lingering on it drains the snap.
            new Keyframe(4500L,
                    new ArmPose(-6.0f, 0.0f, 86.0f, 8.0f),
                    new ArmPose(-6.0f, 0.0f, -86.0f, 8.0f),
                    new LegPose(-14.0f, 5.0f), new LegPose(9.0f, -5.0f),
                    down(0.0f, 0.0f)),

            // --- Phase 6: the crossed X. Forearms swept across each other at the chest, which is
            // the routine's signature shape and the one that used to clip straight through the
            // torso. It survives now because the clamp opens it out only as far as it must.
            new Keyframe(5000L,
                    new ArmPose(-64.0f, 30.0f, 12.0f, 112.0f),
                    new ArmPose(-64.0f, -30.0f, -12.0f, 112.0f),
                    new LegPose(6.0f, -3.0f), new LegPose(-10.0f, 3.0f),
                    up(2.0f, 4.0f)),
            new Keyframe(5500L,
                    new ArmPose(-68.0f, 34.0f, 10.0f, 116.0f),
                    new ArmPose(-68.0f, -34.0f, -10.0f, 116.0f),
                    new LegPose(-10.0f, 3.0f), new LegPose(6.0f, -3.0f),
                    down(-2.0f, -4.0f)),

            // --- Return through the groove, so the loop comes home the way it left rather than
            // cutting from the X straight back to standing.
            new Keyframe(6000L,
                    new ArmPose(-60.0f, 10.0f, 9.0f, 80.0f),
                    new ArmPose(-60.0f, -10.0f, -9.0f, 80.0f),
                    new LegPose(7.0f, -2.0f), new LegPose(-9.0f, 2.0f),
                    up(3.0f, 5.0f)),
            new Keyframe(6500L,
                    new ArmPose(-56.0f, -8.0f, 11.0f, 84.0f),
                    new ArmPose(-56.0f, 8.0f, -11.0f, 84.0f),
                    new LegPose(-9.0f, 2.0f), new LegPose(7.0f, -2.0f),
                    down(-3.0f, -5.0f)),
            new Keyframe(7000L,
                    new ArmPose(-40.0f, 6.0f, 8.0f, 60.0f),
                    new ArmPose(-40.0f, -6.0f, -8.0f, 60.0f),
                    new LegPose(4.0f, -1.0f), new LegPose(-5.0f, 1.0f),
                    up(1.0f, 2.0f)),

            // Settle back to neutral so the wrap to frame 0 is seamless.
            new Keyframe(8000L, REST, REST,
                    LegPose.REST, LegPose.REST, BodyPose.REST)));
}
