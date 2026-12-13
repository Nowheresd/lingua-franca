package com.linguafranca.mixin;

import com.linguafranca.TextTranslator;
import com.linguafranca.dialogue.DialogueFonts;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 浮空字纯渲染层翻译（不篡改 {@code Display.TextDisplay.getText()} 数据模型，完全兼容 Wynntils 浮空字解析）。
 */
@Mixin(targets = "net.minecraft.client.renderer.entity.DisplayRenderer$TextDisplayRenderer")
public abstract class TextDisplayRendererMixin {
    @Unique
    private static java.lang.reflect.Method lingua$split;
    @Unique
    private static boolean lingua$splitFailed;

    @Inject(
            method = "extractRenderState(Lnet/minecraft/world/entity/Display$TextDisplay;Lnet/minecraft/client/renderer/entity/state/TextDisplayEntityRenderState;F)V",
            at = @At("TAIL"), require = 0)
    private void lingua$afterExtract(net.minecraft.world.entity.Display.TextDisplay entity,
                                     net.minecraft.client.renderer.entity.state.TextDisplayEntityRenderState state,
                                     float partial,
                                     CallbackInfo ci) {
        if (!TextTranslator.textDisplayEnabled() || state == null || state.textRenderState == null) {
            return;
        }
        try {
            Component current = state.textRenderState.text();
            if (current == null
                    || DialogueFonts.isLayoutLockedHudFont(current)
                    || TextTranslator.shouldSkipEntityNametag(entity, current)) {
                return;
            }
            Component zh = TextTranslator.safeWorld(current);
            if (zh == current) {
                return;
            }
            var old = state.textRenderState;
            state.textRenderState = new net.minecraft.world.entity.Display.TextDisplay.TextRenderState(
                    zh, old.lineWidth(), old.textOpacity(), old.backgroundColor(), old.flags());
            rebuildCachedInfo(state);
        } catch (Throwable ignored) {
        }
    }

    @Unique
    private void rebuildCachedInfo(
            net.minecraft.client.renderer.entity.state.TextDisplayEntityRenderState state) {
        if (lingua$splitFailed) {
            return;
        }
        try {
            if (lingua$split == null) {
                java.lang.reflect.Method m = getClass().getDeclaredMethod(
                        "splitLines", Component.class, int.class);
                m.setAccessible(true);
                lingua$split = m;
            }
            Object info = lingua$split.invoke(this, state.textRenderState.text(),
                    state.textRenderState.lineWidth());
            state.cachedInfo = (net.minecraft.world.entity.Display.TextDisplay.CachedInfo) info;
        } catch (Throwable t) {
            lingua$splitFailed = true;
        }
    }
}
