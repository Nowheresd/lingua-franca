package com.linguafranca.mixin;

import com.linguafranca.TextTranslator;
import com.linguafranca.dialogue.DialogueFonts;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** 动作栏文本（自动放行 Wynncraft 对话框字体，交给 OverlayMessageMixin 专用管线处理）。 */
@Mixin(net.minecraft.client.multiplayer.ClientPacketListener.class)
public abstract class ActionBarMixin {
    @ModifyVariable(method = "setActionBarText", at = @At("HEAD"), argsOnly = true, require = 0)
    private ClientboundSetActionBarTextPacket lingua$actionBar(ClientboundSetActionBarTextPacket packet) {
        if (packet == null || !TextTranslator.tabBossEnabled(true)) {
            return packet;
        }
        try {
            Component original = packet.text();
            // 对话框、hud/overlay/control 及选角页/血蓝条等自定义排版 HUD 字体绝不走通用 safeHud（否则强切默认字体会把 UI 挤乱）
            if (DialogueFonts.hasDialogueFont(original) || DialogueFonts.hasCustomHudFont(original)) {
                return packet;
            }
            Component translated = TextTranslator.safeHud(original);
            if (translated != original) {
                return new ClientboundSetActionBarTextPacket(translated);
            }
        } catch (Throwable ignored) {
        }
        return packet;
    }
}
