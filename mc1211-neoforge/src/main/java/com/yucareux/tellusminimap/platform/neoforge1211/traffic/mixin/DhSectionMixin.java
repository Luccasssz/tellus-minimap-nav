package com.yucareux.tellusminimap.platform.neoforge1211.traffic.mixin;

import com.yucareux.tellusminimap.platform.neoforge1211.traffic.DhRoadSurface;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.core.render.QuadTree.LodRenderSection", remap = false)
abstract class DhSectionMixin implements DhRoadSurface {
    @Unique private volatile char[] tellusMinimap$tops;

    // DH calls this predicate once for its own section, before recycling the full-data source.
    @ModifyArgs(method = "getRenderSourceForPos(JLcom/seibel/distanthorizons/core/enums/EDhDirection;)Lcom/seibel/distanthorizons/core/dataObjects/render/ColumnRenderSource;",
        at = @At(value = "INVOKE", target = "Lcom/seibel/distanthorizons/core/render/QuadTree/LodRenderSection;coversWholeSection(Lcom/seibel/distanthorizons/core/dataObjects/fullData/sources/FullDataSourceV2;)Z"),
        require = 0)
    private void tellusMinimap$rememberRoadMaterial(Args args) {
        tellusMinimap$tops = DhRoadSurface.Reader.capture(args.get(0));
    }

    @Override public char[] tellusMinimap$roadTops() { return tellusMinimap$tops; }
}
