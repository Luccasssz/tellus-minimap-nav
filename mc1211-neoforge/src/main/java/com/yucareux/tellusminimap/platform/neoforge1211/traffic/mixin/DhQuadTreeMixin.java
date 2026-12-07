package com.yucareux.tellusminimap.platform.neoforge1211.traffic.mixin;

import com.yucareux.tellusminimap.platform.neoforge1211.traffic.DhCoverage;
import java.util.ArrayList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.core.render.QuadTree.LodQuadTree", remap = false)
abstract class DhQuadTreeMixin {
    @Inject(method = "populateListWithEnabledRenderSections(Ljava/util/ArrayList;)V", at = @At("RETURN"), require = 0)
    private void tellusMinimap$coverage(ArrayList<?> sections, CallbackInfo ci) {
        DhCoverage.capture(this, sections);
    }
}
