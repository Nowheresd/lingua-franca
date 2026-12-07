package com.linguafranca.mixin;

import com.linguafranca.ToastOverlay;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.toasts.AdvancementToast;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 预取并标记 {@link AdvancementToast} 绘制上下文，
 * 供 {@link GuiTextTermMixin} 对 {@code minecraft:toast_1/toast_2} 弹窗做零偏移掩码覆盖翻译。
 */
@Mixin(AdvancementToast.class)
public abstract class AdvancementToastMixin {
    private static final String EXTRACT =
            "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/Font;J)V";
    private static final String DRAW_TEXT_FCS =
            "Lnet/minecraft/client/gui/GuiGraphicsExtractor;text("
                    + "Lnet/minecraft/client/gui/Font;"
                    + "Lnet/minecraft/util/FormattedCharSequence;IIIZ)V";
    private static final String DRAW_TEXT_COMP =
            "Lnet/minecraft/client/gui/GuiGraphicsExtractor;text("
                    + "Lnet/minecraft/client/gui/Font;"
                    + "Lnet/minecraft/network/chat/Component;IIIZ)V";

    @Inject(method = "<init>(Lnet/minecraft/advancements/AdvancementHolder;)V", at = @At("TAIL"), require = 0)
    private void lingua$prefetchToast(AdvancementHolder advancement, CallbackInfo ci) {
        ToastOverlay.prefetchToast(advancement);
    }

    @Inject(method = EXTRACT, at = @At(value = "INVOKE", target = DRAW_TEXT_FCS), require = 0)
    private void lingua$beforeToastLine(GuiGraphicsExtractor gfx, Font font, long time, CallbackInfo ci) {
        ToastOverlay.enterToastLine();
    }

    @Inject(method = EXTRACT,
            at = @At(value = "INVOKE", target = DRAW_TEXT_FCS, shift = At.Shift.AFTER),
            require = 0)
    private void lingua$afterToastLine(GuiGraphicsExtractor gfx, Font font, long time, CallbackInfo ci) {
        ToastOverlay.exitToastLine();
    }

    @Inject(method = EXTRACT, at = @At(value = "INVOKE", target = DRAW_TEXT_COMP), require = 0)
    private void lingua$beforeToastHeader(GuiGraphicsExtractor gfx, Font font, long time, CallbackInfo ci) {
        ToastOverlay.enterToastHeader();
    }

    @Inject(method = EXTRACT,
            at = @At(value = "INVOKE", target = DRAW_TEXT_COMP, shift = At.Shift.AFTER),
            require = 0)
    private void lingua$afterToastHeader(GuiGraphicsExtractor gfx, Font font, long time, CallbackInfo ci) {
        ToastOverlay.exitToastHeader();
    }

    @Inject(method = EXTRACT, at = @At("RETURN"), require = 0)
    private void lingua$finishToast(GuiGraphicsExtractor gfx, Font font, long time, CallbackInfo ci) {
        ToastOverlay.resetToastDepth();
    }
}
