package com.linguafranca.mixin;

import com.linguafranca.TextTranslator;
import com.linguafranca.ToastOverlay;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 只翻成就标题（“目标已达成！”）；toast_1/toast_2 自定义字体由 ToastOverlay 零偏移接管。 */
@Mixin(DisplayInfo.class)
public abstract class AdvancementMixin {
    @Inject(method = "title", at = @At("RETURN"), cancellable = true, require = 0)
    private void lingua$title(CallbackInfoReturnable<Component> cir) {
        if (!TextTranslator.advancementsEnabled()) {
            return;
        }
        Component original = cir.getReturnValue();
        if (ToastOverlay.containsToastFont(original)) {
            return;
        }
        Component translated = TextTranslator.hasPrivateGlyphs(original)
                ? TextTranslator.safeHud(original)
                : TextTranslator.translateToastPlain(original);
        if (translated != original) {
            cir.setReturnValue(translated);
        }
    }
}
