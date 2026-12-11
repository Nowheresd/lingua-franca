package com.linguafranca.mixin;

import com.linguafranca.LargeGlyphSupport;
import com.mojang.blaze3d.font.GlyphBitmap;
import com.mojang.blaze3d.font.GlyphInfo;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.font.GlyphStitcher;
import net.minecraft.client.gui.font.glyphs.BakedSheetGlyph;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GlyphStitcher.class)
public abstract class GlyphStitcherMixin {
    @Shadow
    @Final
    private TextureManager textureManager;

    @Shadow
    @Final
    private Identifier texturePrefix;

    @Unique
    private final List<LargeGlyphSupport.AllocatedGlyph> lingua$largeGlyphs = new ArrayList<>();

    @Inject(method = "stitch", at = @At("HEAD"), cancellable = true, require = 0)
    private void lingua$stitchLargeGlyph(
            GlyphInfo info,
            GlyphBitmap bitmap,
            CallbackInfoReturnable<BakedSheetGlyph> cir
    ) {
        if (bitmap == null || !LargeGlyphSupport.needsLargeTexture(bitmap.getPixelWidth(), bitmap.getPixelHeight())) {
            return;
        }
        BakedSheetGlyph baked = LargeGlyphSupport.stitchLarge(
                this.textureManager,
                this.texturePrefix,
                this.lingua$largeGlyphs,
                info,
                bitmap
        );
        if (baked != null) {
            cir.setReturnValue(baked);
        }
    }

    @Inject(method = "reset", at = @At("TAIL"), require = 0)
    private void lingua$releaseLargeGlyphs(CallbackInfo ci) {
        LargeGlyphSupport.releaseAll(this.textureManager, this.lingua$largeGlyphs);
    }
}
