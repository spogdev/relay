import dev.spog.teamlocator.client.emote.*;
import java.lang.reflect.*;

/**
 * Sweeps the whole animation and asserts no arm sample lands inside the body or head.
 * Uses the real ArmCollision + Emotes classes via reflection (they are package-private / client).
 */
public class ClipTest {
    public static void main(String[] args) throws Exception {
        Class<?> col = Class.forName("dev.spog.teamlocator.client.emote.ArmCollision");
        Method resolve = col.getDeclaredMethod("resolve",
            Class.forName("dev.spog.teamlocator.client.emote.EmoteAnimation$ArmPose"), boolean.class);
        Method clear = col.getDeclaredMethod("clear",
            Class.forName("dev.spog.teamlocator.client.emote.EmoteAnimation$ArmPose"), boolean.class);
        resolve.setAccessible(true); clear.setAccessible(true);

        Field danceF = Emotes.class.getDeclaredField("DANCE");
        danceF.setAccessible(true);
        EmoteAnimation dance = (EmoteAnimation) danceF.get(null);

        long dur = dance.durationMillis();
        int badRaw = 0, badResolved = 0, changed = 0, total = 0;
        long firstBad = -1;

        // Step 10ms through several loops to catch wrap-around too.
        for (long t = 0; t < dur * 2; t += 10) {
            for (boolean right : new boolean[]{true, false}) {
                total++;
                Object raw = dance.sample(t, right);
                boolean rawClear = (Boolean) clear.invoke(null, raw, right);
                if (!rawClear) badRaw++;
                Object fixed = resolve.invoke(null, raw, right);
                boolean fixedClear = (Boolean) clear.invoke(null, fixed, right);
                if (!fixedClear) { badResolved++; if (firstBad<0) firstBad=t; }
                if (!raw.equals(fixed)) changed++;
            }
        }
        System.out.printf("duration=%dms samples=%d%n", dur, total);
        System.out.printf("authored poses that would clip : %d (%.1f%%)%n", badRaw, 100.0*badRaw/total);
        System.out.printf("poses adjusted by the clamp    : %d (%.1f%%)%n", changed, 100.0*changed/total);
        System.out.printf("STILL CLIPPING AFTER CLAMP     : %d%n", badResolved);
        if (badResolved > 0) System.out.println("first failure at t=" + firstBad + "ms");
        System.out.println(badResolved == 0 ? "PASS" : "FAIL");
        if (badResolved != 0) System.exit(1);
    }
}
