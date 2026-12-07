package com.yucareux.tellusminimap.platform.neoforge1211.traffic.mixin;

import com.yucareux.tellusminimap.platform.neoforge1211.traffic.TrafficBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "heishan.traffic.TrafficNetwork", remap = false)
abstract class TrafficNetworkMixin {
    @Inject(method = "visit(Lheishan/traffic/TrafficNetwork$Point;DLheishan/traffic/TrafficNetwork$Visitor;)V",
        at = @At("HEAD"), cancellable = true, require = 0)
    private void tellusMinimap$near(@Coerce Object camera, double far, @Coerce Object visitor, CallbackInfo ci) {
        if (TrafficBridge.visit(this, camera, far, visitor)) ci.cancel();
    }

    @Inject(method = "vehicles(Lheishan/traffic/TrafficNetwork$Point;DLheishan/traffic/TrafficNetwork$Vehicles;)V",
        at = @At("RETURN"), require = 0)
    private void tellusMinimap$distant(@Coerce Object camera, double far, @Coerce Object sink, CallbackInfo ci) {
        TrafficBridge.distant(this, far, sink);
    }
}
