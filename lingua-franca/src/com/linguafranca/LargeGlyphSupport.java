package com.linguafranca;

import com.mojang.blaze3d.font.GlyphBitmap;
import com.mojang.blaze3d.font.GlyphInfo;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.FilterMode;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.client.gui.font.GlyphRenderTypes;
import net.minecraft.client.gui.font.glyphs.BakedSheetGlyph;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;

/**
 * Allows bitmap font glyphs larger than vanilla FontTexture's hardcoded 256x256 atlas
 * (e.g. 512x512 2x companion Chinese UI textures) to be allocated on dedicated textures
 * instead of silently falling back to the 5px missing-glyph box.
 */
public final class LargeGlyphSupport {
    static final int VANILLA_FONT_TEXTURE_SIZE = 256;
    static final int MAX_LARGE_GLYPH_SIZE = 2048;
    // Matches vanilla FontTexture.<init> usage mask (COPY_DST | COPY_SRC | TEXTURE_BINDING).
    private static final int TEXTURE_USAGE = 7;
    private static final float UV_INSET = 0.01f;

    private LargeGlyphSupport() {
    }

    public static boolean needsLargeTexture(int width, int height) {
        return width > 0
                && height > 0
                && (width > VANILLA_FONT_TEXTURE_SIZE || height > VANILLA_FONT_TEXTURE_SIZE)
                && width <= MAX_LARGE_GLYPH_SIZE
                && height <= MAX_LARGE_GLYPH_SIZE;
    }

    public static BakedSheetGlyph stitchLarge(
            TextureManager textureManager,
            Identifier texturePrefix,
            List<Identifier> trackedIds,
            GlyphInfo info,
            GlyphBitmap bitmap
    ) {
        if (textureManager == null || texturePrefix == null || info == null || bitmap == null) {
            return null;
        }
        int width = bitmap.getPixelWidth();
        int height = bitmap.getPixelHeight();
        if (!needsLargeTexture(width, height)) {
            return null;
        }

        Identifier id = texturePrefix.withSuffix("_lf_" + trackedIds.size());
        boolean colored = bitmap.isColored();
        GlyphRenderTypes renderTypes = colored
                ? GlyphRenderTypes.createForColorTexture(id)
                : GlyphRenderTypes.createForGrayscaleTexture(id);

        LargeGlyphTexture tex = null;
        boolean registered = false;
        try {
            tex = new LargeGlyphTexture(id::toString, width, height, colored);
            bitmap.upload(0, 0, tex.getTexture());
            textureManager.register(id, tex);
            registered = true;
            trackedIds.add(id);

            float fw = (float) width;
            float fh = (float) height;
            float u0 = UV_INSET / fw;
            float u1 = (fw - UV_INSET) / fw;
            float v0 = UV_INSET / fh;
            float v1 = (fh - UV_INSET) / fh;

            LinguaFrancaTranslate.LOG.info(
                    "[lingua] stitched large font glyph {} ({}x{}, advance={})",
                    id, width, height, info.getAdvance()
            );
            return new BakedSheetGlyph(
                    info,
                    renderTypes,
                    tex.getTextureView(),
                    u0,
                    u1,
                    v0,
                    v1,
                    bitmap.getLeft(),
                    bitmap.getRight(),
                    bitmap.getTop(),
                    bitmap.getBottom()
            );
        } catch (Throwable t) {
            LinguaFrancaTranslate.LOG.warn(
                    "[lingua] failed to stitch large font glyph {} ({}x{}): {}",
                    id, width, height, t.toString()
            );
            if (registered) {
                try {
                    textureManager.release(id);
                } catch (Throwable ignored) {
                }
            } else if (tex != null) {
                try {
                    tex.close();
                } catch (Throwable ignored) {
                }
            }
            return null;
        }
    }

    public static void releaseAll(TextureManager textureManager, List<Identifier> trackedIds) {
        if (trackedIds.isEmpty()) {
            return;
        }
        for (Identifier id : trackedIds) {
            try {
                if (textureManager != null && id != null) {
                    textureManager.release(id);
                }
            } catch (Throwable ignored) {
            }
        }
        trackedIds.clear();
    }

    private static final class LargeGlyphTexture extends AbstractTexture {
        LargeGlyphTexture(Supplier<String> label, int width, int height, boolean colored) {
            GpuDevice device = RenderSystem.getDevice();
            this.texture = device.createTexture(
                    label,
                    TEXTURE_USAGE,
                    colored ? GpuFormat.RGBA8_UNORM : GpuFormat.R8_UNORM,
                    width,
                    height,
                    1,
                    1
            );
            this.sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
            this.textureView = device.createTextureView(this.texture);
        }
    }
}
