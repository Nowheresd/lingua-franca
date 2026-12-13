package com.linguafranca.mixin;

import com.linguafranca.TextTranslator;
import com.linguafranca.dialogue.DialogueFonts;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 浮空字出现时安全预取（经过玩家名/伤害数字/世界标签与本地缓存过滤，绝不浪费 token）：
 * 多人服客户端同步 {@code TextDisplay} 文本走 {@code onSyncedDataUpdated(DATA_TEXT_ID)}，
 * 单人/NBT 读取走 {@code setText}，两处均接管才能确保进房间瞬间即提前并发翻译整块浮空字。
 */
@Mixin(Display.TextDisplay.class)
public abstract class TextDisplayPrefetchMixin {
    @Shadow
    @Final
    private static EntityDataAccessor<Component> DATA_TEXT_ID;

    @Shadow
    private Component getText() {
        throw new AssertionError();
    }

    @Inject(method = "onSyncedDataUpdated", at = @At("TAIL"), require = 0)
    private void lingua$onTextSynced(EntityDataAccessor<?> accessor, CallbackInfo ci) {
        if (accessor != DATA_TEXT_ID) {
            return;
        }
        lingua$prefetchComponent((Display.TextDisplay) (Object) this, this.getText());
    }

    @Inject(method = "setText", at = @At("TAIL"), require = 0)
    private void lingua$prefetch(Component text, CallbackInfo ci) {
        lingua$prefetchComponent((Display.TextDisplay) (Object) this, text);
    }

    @Unique
    private static void lingua$prefetchComponent(Display.TextDisplay entity, Component text) {
        if (text == null || !TextTranslator.textDisplayEnabled()
                || DialogueFonts.isLayoutLockedHudFont(text)
                || TextTranslator.shouldSkipEntityNametag(entity, text)) {
            return;
        }
        try {
            List<String> lines = new ArrayList<>();
            for (String line : text.getString().split("\n", -1)) {
                if (!line.isBlank()) {
                    lines.add(line);
                }
            }
            if (!lines.isEmpty()) {
                TextTranslator.prefetchLines(lines);
            }
        } catch (Throwable ignored) {
        }
    }
}
