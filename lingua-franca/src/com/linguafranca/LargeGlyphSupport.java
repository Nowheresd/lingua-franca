package com.linguafranca;

import com.mojang.blaze3d.font.GlyphBitmap;
import com.mojang.blaze3d.font.GlyphInfo;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.util.List;
import net.minecraft.client.gui.font.GlyphRenderTypes;
import net.minecraft.client.gui.font.glyphs.BakedSheetGlyph;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureResources;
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

    /** Tracks both TextureManager registration id and underlying GPU resources for leak-free release. */
    public record AllocatedGlyph(Identifier id, TextureResources resources) {
    }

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
            List<AllocatedGlyph> tracked,
            GlyphInfo info,
            GlyphBitmap bitmap
    ) {
        if (textureManager == null || texturePrefix == null || tracked == null || info == null || bitmap == null) {
            return null;
        }
        int width = bitmap.getPixelWidth();
        int height = bitmap.getPixelHeight();
        if (!needsLargeTexture(width, height)) {
            return null;
        }

        Identifier id = texturePrefix.withSuffix("_lf_" + tracked.size());
        boolean colored = bitmap.isColored();
        GlyphRenderTypes renderTypes = colored
                ? GlyphRenderTypes.createForColorTexture(id)
                : GlyphRenderTypes.createForGrayscaleTexture(id);

        TextureResources resources = null;
        boolean registered = false;
        try {
            GpuDevice device = RenderSystem.getDevice();
            GpuTexture gpuTexture = device.createTexture(
                    id::toString,
                    TEXTURE_USAGE,
                    colored ? GpuFormat.RGBA8_UNORM : GpuFormat.R8_UNORM,
                    width,
                    height,
                    1,
                    1
            );
            GpuSampler sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
            GpuTextureView textureView = device.createTextureView(gpuTexture);
            resources = new TextureResources(gpuTexture, textureView, sampler);

            bitmap.upload(0, 0, resources.texture());
            textureManager.registerProvider(id, new ExternalTextureProvider(resources));
            registered = true;
            tracked.add(new AllocatedGlyph(id, resources));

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
                    resources.textureView(),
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
            }
            if (resources != null) {
                try {
                    resources.close();
                } catch (Throwable ignored) {
                }
            }
            return null;
        }
    }

    public static void releaseAll(TextureManager textureManager, List<AllocatedGlyph> tracked) {
        if (tracked == null || tracked.isEmpty()) {
            return;
        }
        for (AllocatedGlyph glyph : tracked) {
            if (glyph == null) {
                continue;
            }
            try {
                if (textureManager != null && glyph.id() != null) {
                    textureManager.release(glyph.id());
                }
            } catch (Throwable ignored) {
            }
            try {
                if (glyph.resources() != null) {
                    glyph.resources().close();
                }
            } catch (Throwable ignored) {
            }
        }
        tracked.clear();
    }
}
