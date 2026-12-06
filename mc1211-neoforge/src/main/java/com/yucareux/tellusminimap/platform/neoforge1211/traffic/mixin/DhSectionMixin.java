package com.yucareux.tellusminimap.platform.neoforge1211.traffic.mixin;

import com.yucareux.tellusminimap.platform.neoforge1211.traffic.DhRoadSurface;
import java.util.concurrent.CompletableFuture;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.core.render.QuadTree.LodRenderSection", remap = false)
abstract class DhSectionMixin {
    @Unique private volatile char[] tellusMinimap$pendingTops;

    // DH calls this predicate once for its own section, before recycling the full-data source.
    @ModifyArgs(method = "getRenderSourceForPos(JLcom/seibel/distanthorizons/core/enums/EDhDirection;)Lcom/seibel/distanthorizons/core/dataObjects/render/ColumnRenderSource;",
        at = @At(value = "INVOKE", target = "Lcom/seibel/distanthorizons/core/render/QuadTree/LodRenderSection;coversWholeSection(Lcom/seibel/distanthorizons/core/dataObjects/fullData/sources/FullDataSourceV2;)Z"),
        require = 0)
    private void tellusMinimap$rememberRoadMaterial(Args args) {
        tellusMinimap$pendingTops = DhRoadSurface.Reader.capture(args.get(0));
    }

    // DH allows a single in-flight build per section. Bind the completed mask to the new
    // buffer before the renderer can see that buffer. A failed upload keeps the previous pair.
    @Inject(method = "lambda$uploadToGpuAsync$0(ZLjava/util/concurrent/CompletableFuture;Lcom/seibel/distanthorizons/core/dataObjects/render/bufferBuilding/LodBufferContainer;Ljava/lang/Throwable;)V",
        at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
            target = "Lcom/seibel/distanthorizons/core/render/QuadTree/LodRenderSection;renderBufferContainer:Lcom/seibel/distanthorizons/core/dataObjects/render/bufferBuilding/LodBufferContainer;"),
        require = 0)
    private void tellusMinimap$publishRoadMaterial(boolean complete, CompletableFuture<?> job, @Coerce Object buffer,
                                                  Throwable error, CallbackInfo ci) {
        if (buffer instanceof DhRoadSurface uploaded) uploaded.tellusMinimap$installTops(tellusMinimap$pendingTops);
        tellusMinimap$pendingTops = null;
    }
}
