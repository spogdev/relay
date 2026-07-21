package dev.spog.teamlocator.client.emote;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;

/**
 * A player arm rebuilt as two segments joined at an elbow, so an emote can bend it. The vanilla
 * model cannot: {@code HumanoidModel.leftArm}/{@code rightArm} are each one cuboid with a single
 * pivot at the shoulder, and a cuboid does not bend.
 *
 * <p><b>How the skin survives the cut.</b> The arm is one 12px-tall box in the skin, so splitting it
 * into two 6px boxes means each segment samples half that region. Minecraft derives a box's UVs from
 * its {@code texOffs} plus its dimensions, laying out the faces as
 * {@code [depth][width][width][depth]} across and {@code [depth][height]} down. Because the halves
 * keep the original width and depth and differ only in height, the forearm's UV origin is simply the
 * upper arm's shifted down by the 6px the upper half occupies — {@code texOffs(u, v + UPPER_H)}.
 * The seam therefore falls exactly where the skin's own pixels already meet, and a skin drawn for a
 * straight arm still reads correctly when the elbow is bent.
 *
 * <p>Both arm shapes are handled: classic arms are 4px wide, slim ("Alex") arms 3px, with different
 * x-offsets. Passing the wrong one shifts the whole texture sideways, so the caller must supply the
 * player's actual model.
 *
 * <p>Geometry and UV origins mirror {@code PlayerModel.createMesh} exactly. They are duplicated here
 * rather than derived from the baked model because the vanilla part is a single fused cuboid — there
 * is nothing to split at runtime, so the halves have to be described from scratch.
 */
@Environment(EnvType.CLIENT)
public final class JointedArm {
    /** Full arm height in the vanilla model; the two segments divide this between them. */
    public static final float ARM_H = 12.0f;
    /** Upper-arm height. Half the arm puts the elbow where a human's is, near enough. */
    public static final float UPPER_H = 6.0f;
    /** Forearm height: the remainder, so the pair is exactly as long as the vanilla arm. */
    public static final float LOWER_H = ARM_H - UPPER_H;

    private static final float ARM_D = 4.0f;
    /** Vertical origin of the arm box relative to the shoulder pivot, from vanilla's createMesh. */
    private static final float ARM_Y0 = -2.0f;
    private static final float ARM_Z0 = -2.0f;

    /** Skin UV origins, matching PlayerModel: base layer and the inflated outer sleeve. */
    private static final int LEFT_ARM_U = 32, LEFT_ARM_V = 48;
    private static final int RIGHT_ARM_U = 40, RIGHT_ARM_V = 16;
    private static final int LEFT_SLEEVE_U = 48, LEFT_SLEEVE_V = 48;
    private static final int RIGHT_SLEEVE_U = 40, RIGHT_SLEEVE_V = 32;
    /** The outer skin layer is the same box grown slightly, exactly as vanilla builds sleeves. */
    private static final CubeDeformation SLEEVE_INFLATE = new CubeDeformation(0.25f);

    private static final String UPPER = "upper";
    private static final String LOWER = "lower";
    private static final String UPPER_SLEEVE = "upper_sleeve";
    private static final String LOWER_SLEEVE = "lower_sleeve";

    /** The shoulder part; the forearm hangs off it as a child pivoting at the elbow. */
    private final ModelPart upper;
    private final ModelPart lower;

    private JointedArm(ModelPart upper) {
        this.upper = upper;
        this.lower = upper.getChild(LOWER);
    }

    /**
     * Builds one arm.
     *
     * @param left whether this is the left arm, which uses different skin regions from the right
     * @param slim whether the player's model is the 3px-wide "slim" variant rather than classic
     */
    public static JointedArm create(boolean left, boolean slim) {
        float width = slim ? 3.0f : 4.0f;
        // Box origins, read from PlayerModel.createMesh rather than derived: the left arm sits at
        // -1 in both variants, while the right slim arm is pushed out to -2 so its narrower box
        // still meets the shoulder. Deriving this by mirroring gets the slim right arm wrong.
        float x0 = left ? -1.0f : (slim ? -2.0f : -1.0f);
        int armU = left ? LEFT_ARM_U : RIGHT_ARM_U;
        int armV = left ? LEFT_ARM_V : RIGHT_ARM_V;
        int sleeveU = left ? LEFT_SLEEVE_U : RIGHT_SLEEVE_U;
        int sleeveV = left ? LEFT_SLEEVE_V : RIGHT_SLEEVE_V;

        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();

        // Upper arm: the top half of the vanilla box, pivoting at the shoulder (its own origin).
        PartDefinition upper = root.addOrReplaceChild(UPPER,
                CubeListBuilder.create()
                        .texOffs(armU, armV)
                        .addBox(x0, ARM_Y0, ARM_Z0, width, UPPER_H, ARM_D),
                PartPose.ZERO);
        upper.addOrReplaceChild(UPPER_SLEEVE,
                CubeListBuilder.create()
                        .texOffs(sleeveU, sleeveV)
                        .addBox(x0, ARM_Y0, ARM_Z0, width, UPPER_H, ARM_D, SLEEVE_INFLATE),
                PartPose.ZERO);

        // Forearm: a child pivoting at the elbow, which sits UPPER_H below the shoulder. Its box is
        // drawn from y=0 downward because the pivot has already moved to the elbow, and its UVs skip
        // the rows the upper arm consumed so the texture continues rather than repeating.
        PartDefinition lower = upper.addOrReplaceChild(LOWER,
                CubeListBuilder.create()
                        .texOffs(armU, armV + (int) UPPER_H)
                        .addBox(x0, 0.0f, ARM_Z0, width, LOWER_H, ARM_D),
                PartPose.offset(0.0f, ARM_Y0 + UPPER_H, 0.0f));
        lower.addOrReplaceChild(LOWER_SLEEVE,
                CubeListBuilder.create()
                        .texOffs(sleeveU, sleeveV + (int) UPPER_H)
                        .addBox(x0, 0.0f, ARM_Z0, width, LOWER_H, ARM_D, SLEEVE_INFLATE),
                PartPose.ZERO);

        // 64x64: the modern skin layout, which every skin has used since 1.8.
        return new JointedArm(LayerDefinition.create(mesh, 64, 64).bakeRoot().getChild(UPPER));
    }

    /**
     * Poses the joint.
     *
     * @param shoulderX shoulder pitch in radians, matching the vanilla arm's xRot convention
     * @param shoulderY shoulder yaw in radians
     * @param shoulderZ shoulder roll in radians
     * @param elbow     elbow bend in radians; positive folds the forearm forward, 0 is straight
     */
    public void pose(float shoulderX, float shoulderY, float shoulderZ, float elbow) {
        upper.setRotation(shoulderX, shoulderY, shoulderZ);
        // Only pitch: a real elbow is a hinge, so exposing yaw/roll here would let a pose bend the
        // arm in directions an arm does not go.
        lower.setRotation(elbow, 0.0f, 0.0f);
    }

    /**
     * Draws the arm. The caller supplies a stack already positioned at the shoulder, so this renders
     * in place of the vanilla part rather than alongside it.
     */
    public void render(PoseStack matrices, VertexConsumer consumer, int light, int overlay) {
        upper.render(matrices, consumer, light, overlay);
    }

    /** Restores the rest pose, so a stale bend cannot leak into the next emote. */
    public void reset() {
        upper.setRotation(0.0f, 0.0f, 0.0f);
        lower.setRotation(0.0f, 0.0f, 0.0f);
    }
}
