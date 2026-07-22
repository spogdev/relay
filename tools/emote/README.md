# Emote collision harnesses

Two standalone checks for the emote rig. They are not part of the Gradle build: the mod module has
no test source set, and giving it one means pulling Minecraft onto a test runtime classpath — a
build change out of proportion to two checks. They run against the compiled classes instead.

- **`ClipTest`** sweeps the whole `Emotes.DANCE` loop at 10ms and asserts no arm sample lands inside
  the body or head box. Run it after editing any keyframe.
- **`ClampTest`** feeds `ArmCollision` deliberately bad poses and asserts it rescues each one. Run it
  after editing the solver, so a clamp that has quietly stopped clamping is caught.

`ClipTest` reporting `poses adjusted by the clamp: 0` is the healthy result — it means the authored
poses are clean on their own and the clamp is a safety net rather than a crutch.

## Running

Build first (`./gradlew compileJava`), then, adjusting the JDK path to a Java 25 install:

```
JDK=~/.jdks/openjdk-25.0.2/bin
CLS=build/classes/java/main
JOML=$(find ~/.gradle/caches/modules-2 -name 'joml-*.jar' | grep -v sources | head -1)
MC=$(find ~/.gradle/caches/fabric-loom/minecraftMaven -name 'minecraft-merged-deobf-*.jar' | head -1)

"$JDK/javac" -nowarn -cp "$CLS;$JOML;$MC" tools/emote/*.java -d tools/emote/out
"$JDK/java" -cp "tools/emote/out;$CLS;$JOML;$MC" ClipTest
"$JDK/java" -cp "tools/emote/out;$CLS;$JOML;$MC" ClampTest
```

Use `;` between classpath entries on Windows and `:` elsewhere. Both exit non-zero on failure.

## Why these exist

The first version of the dance clipped through the torso, and the cause was not what it looked like.
Three separate bugs were found by these harnesses, none of which were visible by reading the code:

1. **Rotation order.** The forward kinematics applied X, Y, Z in written order, but vanilla builds
   `Matrix3f.rotationZYX(z, y, x)` — a product in which the rightmost factor acts on the vector
   first. The predicted arm position was off by up to 8 units, so the clamp was checking a pose that
   never rendered.
2. **Collision margin.** The body box was padded outward by half an arm's thickness, on the
   reasoning that the kinematics tracks a centre line. But the shoulder pivot sits 5 out from centre
   while the torso edge is at 4, so that padding flagged the *rest pose* as a collision — 87% of the
   loop was reported clipping. Vanilla arms are meant to touch the torso.
3. **Roll signs.** `shoulderZ` is handed to `ModelPart.setRotation` unmirrored, so the direction that
   swings an arm outward is opposite per side: positive for the right arm, negative for the left.
   Several keyframes had it backwards, which is what actually drove the arms through the chest. The
   original comment in `Emotes` asserted the opposite convention.

Only the third was the visible bug. The first two were introduced while fixing it and would have
masked it.
