package com.linguafranca.mixin;

import com.linguafranca.BossBarOverlay;
import com.linguafranca.HudRenderScope;
import com.linguafranca.TextTranslator;
import com.linguafranca.dialogue.DialogueFonts;
import net.minecraft.network.chat.Component;
import net.minecraft.world.BossEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Boss 条名称（仅在 {@code BossHealthOverlay.extractRenderState} 绘制瞬间生效）：
 * <ul>
 *   <li>非渲染期始终返回原英文，完全兼容 Wynntils {@code DeathScreenBar}/{@code RaidBar}/{@code LootrunBar} 等追踪器；</li>
 *   <li>自动跳过 {@code screen/static} 等自定义画布字体与 Origin Realms {@code boss_bar_1/2/3}。</li>
 * </ul>
 */
@Mixin(BossEvent.class)
public abstract class BossBarMixin {
    @Inject(method = "getName", at = @At("RETURN"), cancellable = true, require = 0)
    private void lingua$name(CallbackInfoReturnable<Component> cir) {
        if (!HudRenderScope.inBossBar() || !TextTranslator.tabBossEnabled(false)) {
            return;
        }
        Component original = cir.getReturnValue();
        if (original == null
                || DialogueFonts.isLayoutLockedHudFont(original)
                || BossBarOverlay.containsBossBarFont(original)) {
            return;
        }
        Component translated = TextTranslator.safeHud(original);
        if (translated != original) {
            cir.setReturnValue(translated);
        }
    }
}
