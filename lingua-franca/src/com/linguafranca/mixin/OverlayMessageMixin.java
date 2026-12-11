package com.linguafranca.mixin;

import com.linguafranca.TextTranslator;
import com.linguafranca.core.Normalizer;
import com.linguafranca.dialogue.DialogueFonts;
import com.linguafranca.dialogue.WynnDialogueTranslator;
import net.minecraft.client.gui.Font;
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
 * 接管 Wynncraft 对话框与动作栏提示（Hud#overlayMessageString）：
 * <ul>
 *   <li>setOverlayMessage 时仅记录原始组件并推进打字机状态机，不篡改原字段（兼容 Wynntils 解析）；</li>
 *   <li>extractOverlayMessage 渲染瞬间临时替换为中文组件，绘制完毕立即恢复：
 *       对话框与 {@code hud/overlay/control} 走零偏移专属管线，其余纯文本/按键提示（如骑乘下马提示）走 {@code safeHud} 兜底。</li>
 * </ul>
 */
@Mixin(Hud.class)
public abstract class OverlayMessageMixin {
    @Shadow
    private Component overlayMessageString;

    @Shadow
    private int overlayMessageTime;

    @Shadow
    public abstract Font getFont();

    @Unique
    private Component lingua$rawDialogue;

    @Unique
    private Component lingua$savedOverlay;

    @Inject(
            method = "setOverlayMessage(Lnet/minecraft/network/chat/Component;Z)V",
            at = @At("HEAD"),
            require = 0
    )
    private void lingua$onSetOverlayMessage(Component message, boolean animateColor, CallbackInfo ci) {
        try {
            if (message != null && TextTranslator.dialogueEnabled() && DialogueFonts.hasDialogueFont(message)) {
                this.lingua$rawDialogue = message;
                WynnDialogueTranslator.observe(message);
            } else {
                if (this.lingua$rawDialogue != null) {
                    this.lingua$rawDialogue = null;
                    WynnDialogueTranslator.clearSession();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @Inject(
            method = "extractOverlayMessage(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V",
            at = @At("HEAD"),
            require = 0
    )
    private void lingua$beforeExtractOverlay(GuiGraphicsExtractor gfx, CallbackInfo ci) {
        this.lingua$savedOverlay = null;
        if (this.overlayMessageString == null || this.overlayMessageTime <= 0) {
            return;
        }
        try {
            if (this.lingua$rawDialogue != null
                    && this.overlayMessageString == this.lingua$rawDialogue
                    && TextTranslator.dialogueEnabled()) {
                Font font = this.getFont();
                if (font == null) {
                    return;
                }
                Component rendered = WynnDialogueTranslator.resolveForRender(this.lingua$rawDialogue, font);
                if (rendered != null && rendered != this.overlayMessageString) {
                    this.lingua$savedOverlay = this.overlayMessageString;
                    this.overlayMessageString = rendered;
                }
                return;
            }
            // 兜底：仅对纯默认字体的普通英文覆盖提示（绝不触碰选角页 hud/selector 等自定义排版字体！）做瞬时替换并恢复
            if (TextTranslator.tabBossEnabled(true)
                    && !DialogueFonts.hasDialogueFont(this.overlayMessageString)
                    && !DialogueFonts.hasCustomHudFont(this.overlayMessageString)) {
                String rawStr = this.overlayMessageString.getString();
                if (rawStr != null && !rawStr.isBlank()
                        && Normalizer.hasLatinLetter(rawStr)
                        && !Normalizer.isMostlyCjk(rawStr)) {
                    Component translated = TextTranslator.safeHud(this.overlayMessageString);
                    if (translated != null && translated != this.overlayMessageString) {
                        this.lingua$savedOverlay = this.overlayMessageString;
                        this.overlayMessageString = translated;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @Inject(
            method = "extractOverlayMessage(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V",
            at = @At("RETURN"),
            require = 0
    )
    private void lingua$afterExtractOverlay(GuiGraphicsExtractor gfx, CallbackInfo ci) {
        if (this.lingua$savedOverlay != null) {
            this.overlayMessageString = this.lingua$savedOverlay;
            this.lingua$savedOverlay = null;
        }
    }
}
