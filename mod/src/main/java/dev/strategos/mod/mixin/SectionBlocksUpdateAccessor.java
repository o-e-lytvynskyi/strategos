package dev.strategos.mod.mixin;

import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Allows rejecting sections by bounds before vanilla iterates their entries. */
@Mixin(ClientboundSectionBlocksUpdatePacket.class)
public interface SectionBlocksUpdateAccessor {
    @Accessor("sectionPos")
    SectionPos strategos$sectionPos();
}
