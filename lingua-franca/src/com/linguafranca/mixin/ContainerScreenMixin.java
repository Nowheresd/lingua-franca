package com.linguafranca.mixin;

import com.linguafranca.MenuNoteOverlay;
import com.linguafranca.TextTranslator;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 容器界面：打开时预取整屏物品文本，并在绘制 {@code this.title}（ordinal=0）时标记上下文，
 * 以便 {@link GuiTextTermMixin} 通过掩码覆盖接管其中的侧边说明框（{@code menus/hud}）、
 * 日志正文（{@code journal_r1..r16}）与白名单自定义界面标题/标签，其余贴图与字形保持原样。
 */
@Mixin(AbstractContainerScreen.class)
public abstract class ContainerScreenMixin {
    private static final String EXTRACT_LABELS =
            "extractLabels(Lnet/minecraft/client/gui/GuiGraphicsExtractor;II)V";
    private static final String DRAW_TEXT_COMP_SHADOW =
            "Lnet/minecraft/client/gui/GuiGraphicsExtractor;text("
                    + "Lnet/minecraft/client/gui/Font;"
                    + "Lnet/minecraft/network/chat/Component;IIIZ)V";

    @Inject(method = "init", at = @At("TAIL"))
    private void lingua$prefetch(CallbackInfo ci) {
        try {
            AbstractContainerScreen<?> self = (AbstractContainerScreen<?>) (Object) this;
            TextTranslator.prefetchContainer(self.getMenu());
        } catch (Throwable ignored) {
        }
    }

    @Inject(method = EXTRACT_LABELS,
            at = @At(value = "INVOKE", target = DRAW_TEXT_COMP_SHADOW, ordinal = 0),
            require = 0)
    private void lingua$beforeTitle(GuiGraphicsExtractor gfx, int mouseX, int mouseY, CallbackInfo ci) {
        MenuNoteOverlay.enterTitle();
    }

    @Inject(method = EXTRACT_LABELS,
            at = @At(value = "INVOKE", target = DRAW_TEXT_COMP_SHADOW, ordinal = 0, shift = At.Shift.AFTER),
            require = 0)
    private void lingua$afterTitle(GuiGraphicsExtractor gfx, int mouseX, int mouseY, CallbackInfo ci) {
        MenuNoteOverlay.exitTitle();
    }

    @Inject(method = EXTRACT_LABELS, at = @At("RETURN"), require = 0)
    private void lingua$finishLabels(GuiGraphicsExtractor gfx, int mouseX, int mouseY, CallbackInfo ci) {
        MenuNoteOverlay.resetTitleDepth();
    }
}
