package com.linguafranca.mixin;

import com.linguafranca.TextTranslator;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tab 列表标题/页脚在收到数据包时只设置一次，若那时译文还没回来就永远是英文。
 * 这里在每次绘制前重新取一次（仅在按住 Tab 且命中缓存时生效，开销极低）。
 */
@Mixin(PlayerTabOverlay.class)
public abstract class TabHeaderRefreshMixin {
    @Shadow
    private Component header;

    @Shadow
    private Component footer;

    @Inject(method = "extractRenderState", at = @At("HEAD"), require = 0)
    private void lingua$refresh(net.minecraft.client.gui.GuiGraphicsExtractor gfx, int width,
                                net.minecraft.world.scores.Scoreboard scoreboard,
                                net.minecraft.world.scores.Objective objective,
                                CallbackInfo ci) {
        if (!TextTranslator.tabHeaderFooterEnabled()) {
            return;
        }
        try {
            Component curHeader = this.header;
            if (curHeader != null) {
                Component fixed = TextTranslator.safeTabHeaderFooter(curHeader);
                if (fixed != curHeader) {
                    this.header = fixed;
                }
            }
            Component curFooter = this.footer;
            if (curFooter != null) {
                Component fixed = TextTranslator.safeTabHeaderFooter(curFooter);
                if (fixed != curFooter) {
                    this.footer = fixed;
                }
            }
        } catch (Throwable ignored) {
        }
    }
}
