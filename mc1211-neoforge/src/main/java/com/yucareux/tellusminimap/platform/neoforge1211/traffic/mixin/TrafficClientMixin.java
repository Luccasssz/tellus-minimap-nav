package com.yucareux.tellusminimap.platform.neoforge1211.traffic.mixin;

import com.yucareux.tellusminimap.platform.neoforge1211.traffic.TrafficBridge;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "heishan.traffic.TrafficClient", remap = false)
abstract class TrafficClientMixin {
    @Inject(method = "tick(Lnet/minecraft/client/Minecraft;Lnet/minecraft/client/KeyMapping;Lnet/minecraft/client/KeyMapping;)V",
        at = @At("RETURN"), require = 0)
    private void tellusMinimap$tick(Minecraft mc, KeyMapping first, KeyMapping second, CallbackInfo ci) {
        TrafficBridge.tick(this);
    }

    @Inject(method = "refresh(Ljava/nio/file/Path;Ljava/lang/String;)V", at = @At("RETURN"), require = 0)
    private void tellusMinimap$afterExportPoll(CallbackInfo ci) {
        TrafficBridge.afterFileCheck(this);
    }

    @Inject(method = "canDraw()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void tellusMinimap$canDraw(CallbackInfoReturnable<Boolean> cir) {
        int draw = TrafficBridge.canDraw(this);
        if (draw >= 0) cir.setReturnValue(draw == 1);
    }

    @Inject(method = "trafficRange(D)D", at = @At("RETURN"), cancellable = true, require = 0)
    private void tellusMinimap$range(double vanilla, CallbackInfoReturnable<Double> cir) {
        cir.setReturnValue(TrafficBridge.range(this, cir.getReturnValueD()));
    }
}
