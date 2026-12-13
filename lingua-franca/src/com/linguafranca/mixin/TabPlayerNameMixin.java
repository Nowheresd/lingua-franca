package com.linguafranca.mixin;

import com.linguafranca.HudRenderScope;
import com.linguafranca.TextTranslator;
import com.linguafranca.dialogue.DialogueFonts;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Tab 列表条目显示名（仅在按住 Tab 绘制 {@code PlayerTabOverlay.extractRenderState} 瞬间生效）：
 * <ul>
 *   <li>不再在 {@code setTabListDisplayName} 持久篡改数据，也不在平时后台空跑；</li>
 *   <li>Wynntils 读取 Tab 列表解析世界号/队伍/好友/公会时始终拿到 100% 原始英文。</li>
 * </ul>
 */
@Mixin(PlayerInfo.class)
public abstract class TabPlayerNameMixin {
    @Inject(method = "getTabListDisplayName", at = @At("RETURN"), cancellable = true, require = 0)
    private void lingua$get(CallbackInfoReturnable<Component> cir) {
        if (!HudRenderScope.inTabList() || !TextTranslator.tabBossEnabled(true)) {
            return;
        }
        Component original = cir.getReturnValue();
        if (original == null
                || DialogueFonts.isLayoutLockedHudFont(original)
                || TextTranslator.shouldSkipTabEntry((PlayerInfo) (Object) this, original)) {
            return;
        }
        Component translated = TextTranslator.safeHud(original);
        if (translated != original) {
            cir.setReturnValue(translated);
        }
    }
}
