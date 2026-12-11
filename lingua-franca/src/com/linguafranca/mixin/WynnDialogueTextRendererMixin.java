package com.linguafranca.mixin;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GlyphSource;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import com.linguafranca.dialogue.WynnDialogueFontFallback;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

@Mixin(Font.class)
public abstract class WynnDialogueTextRendererMixin {
    @Shadow
    @Final
    private Font.Provider provider;

    @Unique
    private final Map<GlyphSource, GlyphSource> lingua$fallbackProviders =
            Collections.synchronizedMap(new WeakHashMap<>());

    @Inject(method = "getGlyphSource", at = @At("RETURN"), cancellable = true, require = 0)
    private void lingua$resolveDialogueGlyphs(
            FontDescription source,
            CallbackInfoReturnable<GlyphSource> cir
    ) {
        if (!WynnDialogueFontFallback.isDialogueFont(source)) {
            return;
        }
        GlyphSource target = cir.getReturnValue();
        GlyphSource fallback = provider.glyphs(FontDescription.DEFAULT);
        if (target == null || fallback == null || target == fallback) {
            return;
        }
        GlyphSource wrapped = lingua$fallbackProviders.get(target);
        if (wrapped == null) {
            wrapped = WynnDialogueFontFallback.provider(provider, Style.EMPTY.withFont(source));
            if (wrapped != null) {
                lingua$fallbackProviders.put(target, wrapped);
            }
        }
        if (wrapped != null) {
            cir.setReturnValue(wrapped);
        }
    }
}
