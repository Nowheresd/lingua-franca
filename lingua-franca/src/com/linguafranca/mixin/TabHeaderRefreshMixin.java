package com.linguafranca.mixin;

import com.linguafranca.HudRenderScope;
import com.linguafranca.TextTranslator;
import com.linguafranca.dialogue.DialogueFonts;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tab 列表渲染期瞬时翻译（HEAD 替换、RETURN 立即恢复）：
 * <ul>
 *   <li>绝不持久篡改 {@code header}/{@code footer}，也不在未按 Tab 时空跑；</li>
 *   <li>同时标记 {@link HudRenderScope#enterTabList()}，让 {@link TabPlayerNameMixin} 与 {@link ObjectiveMixin}
 *       仅在绘制 Tab 界面瞬间返回译文，Wynntils 读取世界号/队伍/公会/好友列表始终拿到原始英文；</li>
 *   <li>译文异步回来后下一帧自动刷新，无需等服务器重发包。</li>
 * </ul>
 */
@Mixin(PlayerTabOverlay.class)
public abstract class TabHeaderRefreshMixin {
    @Shadow
    private Component header;

    @Shadow
    private Component footer;

    @Unique
    private Component lingua$savedHeader;

    @Unique
    private Component lingua$savedFooter;

    @Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V",
            at = @At("HEAD"), require = 0)
    private void lingua$beforeTabRender(net.minecraft.client.gui.GuiGraphicsExtractor gfx, CallbackInfo ci) {
        this.lingua$savedHeader = null;
        this.lingua$savedFooter = null;
        HudRenderScope.enterTabList();
        if (!TextTranslator.tabHeaderFooterEnabled()) {
            return;
        }
        try {
            Component curHeader = this.header;
            if (curHeader != null && !DialogueFonts.isLayoutLockedHudFont(curHeader)) {
                Component fixed = TextTranslator.safeTabHeaderFooter(curHeader);
                if (fixed != null && fixed != curHeader) {
                    this.lingua$savedHeader = curHeader;
                    this.header = fixed;
                }
            }
            Component curFooter = this.footer;
            if (curFooter != null && !DialogueFonts.isLayoutLockedHudFont(curFooter)) {
                Component fixed = TextTranslator.safeTabHeaderFooter(curFooter);
                if (fixed != null && fixed != curFooter) {
                    this.lingua$savedFooter = curFooter;
                    this.footer = fixed;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V",
            at = @At("RETURN"), require = 0)
    private void lingua$afterTabRender(net.minecraft.client.gui.GuiGraphicsExtractor gfx, CallbackInfo ci) {
        if (this.lingua$savedHeader != null) {
            this.header = this.lingua$savedHeader;
            this.lingua$savedHeader = null;
        }
        if (this.lingua$savedFooter != null) {
            this.footer = this.lingua$savedFooter;
            this.lingua$savedFooter = null;
        }
        HudRenderScope.resetTabList();
    }
}
