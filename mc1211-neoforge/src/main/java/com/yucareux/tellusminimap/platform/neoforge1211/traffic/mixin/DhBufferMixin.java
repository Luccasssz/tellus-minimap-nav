package com.yucareux.tellusminimap.platform.neoforge1211.traffic.mixin;

import com.yucareux.tellusminimap.platform.neoforge1211.traffic.DhRoadSurface;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodBufferContainer", remap = false)
abstract class DhBufferMixin implements DhRoadSurface {
    @Unique private volatile char[] tellusMinimap$tops;
    @Override public char[] tellusMinimap$roadTops() { return tellusMinimap$tops; }
    @Override public void tellusMinimap$installTops(char[] tops) { tellusMinimap$tops = tops; }

    @Inject(method = "close()V", at = @At("HEAD"), require = 0)
    private void tellusMinimap$retire(CallbackInfo ci) { tellusMinimap$tops = null; }
}
