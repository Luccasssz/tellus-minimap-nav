package com.yucareux.tellusminimap.client.compat;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/** Explicit per-draw tint for the modern GUI pipeline. */
public final class ModernDraw {
    private ModernDraw() {}

    public static void blit(GuiGraphicsExtractor graphics, Identifier texture, int x, int y,
                            int width, int height, float u, float v,
                            int regionWidth, int regionHeight, int textureWidth, int textureHeight, int color) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, u, v,
            width, height, regionWidth, regionHeight, textureWidth, textureHeight, color);
    }

    public static int alpha(float alpha) {
        return (Math.round(Math.max(0, Math.min(1, alpha)) * 255) << 24) | 0xFFFFFF;
    }
}
