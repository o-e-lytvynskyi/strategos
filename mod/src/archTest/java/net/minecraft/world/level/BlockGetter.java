package net.minecraft.world.level;

/** Same-named stub for M13 T16b's fixtures: the read methods a block getter declares (Level's own are above). */
public interface BlockGetter {
    Object getBlockState(Object pos);

    Object getFluidState(Object pos);

    Object getBlockEntity(Object pos);
}
