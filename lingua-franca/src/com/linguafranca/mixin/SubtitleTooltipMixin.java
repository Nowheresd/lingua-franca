package com.linguafranca.mixin;

import com.linguafranca.BlockTooltipOverlay;
import com.linguafranca.TitleOverlay;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 接管 {@code Hud.extractTitle} 绘制主标题（ordinal=0，4x 缩放）与副标题（ordinal=1，2x 缩放）：
 * <ul>
 *   <li>HEAD/RETURN 瞬时替换为译文组件，渲染结束立即恢复原字段（完全兼容 Wynntils 等事件解析模组）；</li>
 *   <li>标记 title 时机给 {@link TitleOverlay} 重绘 Wynncraft 阵亡横幅（红骷髅 + 你已阵亡 + 分割线）；</li>
 *   <li>标记 subtitle 时机给 {@link BlockTooltipOverlay} 接管 Origin Realms 多行方块提示框，
 *       避免使用 {@code @Redirect} 与其它 HUD 模组冲突。</li>
 * </ul>
 */
@Mixin(Hud.class)
public abstract class SubtitleTooltipMixin {
    private static final String EXTRACT_TITLE =
            "extractTitle(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V";
    private static final String TEXT_WITH_BACKDROP =
            "Lnet/minecraft/client/gui/GuiGraphicsExtractor;textWithBackdrop("
                    + "Lnet/minecraft/client/gui/Font;"
                    + "Lnet/minecraft/network/chat/Component;IIII)V";

    @Shadow
    private Component title;

    @Shadow
    private Component subtitle;

    @Shadow
    private int titleTime;

    @Unique
    private Component lingua$savedTitle;

    @Unique
    private Component lingua$savedSubtitle;

    @Inject(method = EXTRACT_TITLE, at = @At("HEAD"), require = 0)
    private void lingua$beforeExtractTitle(GuiGraphicsExtractor gfx, CallbackInfo ci) {
        this.lingua$savedTitle = null;
        this.lingua$savedSubtitle = null;
        if (this.title == null || this.titleTime <= 0) {
            return;
        }
        try {
            Component zhTitle = TitleOverlay.translateTitleComponent(this.title);
            if (zhTitle != null && zhTitle != this.title) {
                this.lingua$savedTitle = this.title;
                this.title = zhTitle;
            }
            if (this.subtitle != null) {
                Component zhSub = TitleOverlay.translateSubtitleComponent(this.subtitle);
                if (zhSub != null && zhSub != this.subtitle) {
                    this.lingua$savedSubtitle = this.subtitle;
                    this.subtitle = zhSub;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @Inject(method = EXTRACT_TITLE,
            at = @At(value = "INVOKE", target = TEXT_WITH_BACKDROP, ordinal = 0),
            require = 0)
    private void lingua$beforeTitleDraw(GuiGraphicsExtractor gfx, CallbackInfo ci) {
        TitleOverlay.enterTitle();
    }

    @Inject(method = EXTRACT_TITLE,
            at = @At(value = "INVOKE", target = TEXT_WITH_BACKDROP, ordinal = 0, shift = At.Shift.AFTER),
            require = 0)
    private void lingua$afterTitleDraw(GuiGraphicsExtractor gfx, CallbackInfo ci) {
        TitleOverlay.exitTitle();
    }

    @Inject(method = EXTRACT_TITLE,
            at = @At(value = "INVOKE", target = TEXT_WITH_BACKDROP, ordinal = 1),
            require = 0)
    private void lingua$beforeSubtitle(GuiGraphicsExtractor gfx, CallbackInfo ci) {
        BlockTooltipOverlay.enterSubtitle();
    }

    @Inject(method = EXTRACT_TITLE,
            at = @At(value = "INVOKE", target = TEXT_WITH_BACKDROP, ordinal = 1, shift = At.Shift.AFTER),
            require = 0)
    private void lingua$afterSubtitle(GuiGraphicsExtractor gfx, CallbackInfo ci) {
        BlockTooltipOverlay.exitSubtitle();
    }

    @Inject(method = EXTRACT_TITLE, at = @At("RETURN"), require = 0)
    private void lingua$finishTitle(GuiGraphicsExtractor gfx, CallbackInfo ci) {
        if (this.lingua$savedTitle != null) {
            this.title = this.lingua$savedTitle;
            this.lingua$savedTitle = null;
        }
        if (this.lingua$savedSubtitle != null) {
            this.subtitle = this.lingua$savedSubtitle;
            this.lingua$savedSubtitle = null;
        }
        TitleOverlay.resetTitleDepth();
        BlockTooltipOverlay.resetSubtitleDepth();
    }
}
