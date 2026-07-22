import java.lang.reflect.*;
/** Feed the clamp deliberately-bad poses and confirm it rescues them. */
public class ClampTest {
    public static void main(String[] a) throws Exception {
        Class<?> ap = Class.forName("dev.spog.teamlocator.client.emote.EmoteAnimation$ArmPose");
        Constructor<?> mk = ap.getDeclaredConstructor(float.class,float.class,float.class,float.class);
        mk.setAccessible(true);
        Class<?> col = Class.forName("dev.spog.teamlocator.client.emote.ArmCollision");
        Method resolve = col.getDeclaredMethod("resolve", ap, boolean.class);
        Method clear   = col.getDeclaredMethod("clear", ap, boolean.class);
        resolve.setAccessible(true); clear.setAccessible(true);

        // Poses that drive an arm straight into the chest.
        float[][] bad = {
            {-55f,  25f, -20f, 95f},   // right arm rolled inward + yawed across
            {-55f, -25f,  20f, 95f},   // left mirrored
            {-70f,  40f, -30f,110f},   // hard cross
            {  0f,   0f, -60f,  0f},   // right arm rolled flat into the torso
            {  0f,   0f,  60f,  0f},   // left arm rolled flat into the torso
        };
        int rescued=0, wasBad=0;
        for (float[] p : bad) {
            for (boolean right : new boolean[]{true,false}) {
                Object pose = mk.newInstance(p[0],p[1],p[2],p[3]);
                boolean before = (Boolean) clear.invoke(null, pose, right);
                Object fixed = resolve.invoke(null, pose, right);
                boolean after = (Boolean) clear.invoke(null, fixed, right);
                if (!before) { wasBad++; if (after) rescued++; }
                System.out.printf("%s roll=%+5.0f yaw=%+5.0f : clearBefore=%-5s clearAfter=%-5s %s%n",
                    right?"R":"L", p[2], p[1], before, after, before? "(already fine)" : (after?"RESCUED":"STILL BAD"));
            }
        }
        System.out.printf("%nbad poses: %d, rescued: %d%n", wasBad, rescued);
        System.out.println(wasBad>0 && rescued==wasBad ? "PASS - clamp works" : "FAIL");
        if (!(wasBad>0 && rescued==wasBad)) System.exit(1);
    }
}
