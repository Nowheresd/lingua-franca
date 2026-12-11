package com.linguafranca.mixin;

import com.linguafranca.BossBarOverlay;
import com.linguafranca.HudRenderScope;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.BossHealthOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 标记 {@link BossHealthOverlay#extractRenderState} 渲染期：
 * <ul>
 *   <li>HEAD/RETURN 标记 {@link HudRenderScope#enterBossBar()}，使 {@link BossBarMixin} 仅在绘制时返回中文，
 *       绝不干扰 Wynntils 的 {@code TrackedBar} 解析；</li>
 *   <li>绘制名称瞬间标记 {@link BossBarOverlay} 上下文，供 {@link GuiTextTermMixin} 零偏移接管 {@code boss_bar_1/2/3}。</li>
 * </ul>
 */
@Mixin(BossHealthOverlay.class)
public abstract class BossHealthOverlayMixin {
    private static final String EXTRACT =
            "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V";
    private static final String DRAW_TEXT_COMP =
            "Lnet/minecraft/client/gui/GuiGraphicsExtractor;text("
                    + "Lnet/minecraft/client/gui/Font;"
                    + "Lnet/minecraft/network/chat/Component;III)V";

    @Inject(method = EXTRACT, at = @At("HEAD"), require = 0)
    private void lingua$startBossBar(GuiGraphicsExtractor gfx, CallbackInfo ci) {
        HudRenderScope.enterBossBar();
    }

    @Inject(method = EXTRACT, at = @At(value = "INVOKE", target = DRAW_TEXT_COMP), require = 0)
    private void lingua$beforeBossText(GuiGraphicsExtractor gfx, CallbackInfo ci) {
        BossBarOverlay.enterBossBar();
    }

    @Inject(method = EXTRACT,
            at = @At(value = "INVOKE", target = DRAW_TEXT_COMP, shift = At.Shift.AFTER),
            require = 0)
    private void lingua$afterBossText(GuiGraphicsExtractor gfx, CallbackInfo ci) {
        BossBarOverlay.exitBossBar();
    }

    @Inject(method = EXTRACT, at = @At("RETURN"), require = 0)
    private void lingua$finishBossBar(GuiGraphicsExtractor gfx, CallbackInfo ci) {
        HudRenderScope.resetBossBar();
        BossBarOverlay.resetBossBarDepth();
    }
}
