package com.linguafranca.mixin;

import com.linguafranca.HudRenderScope;
import com.linguafranca.TextTranslator;
import com.linguafranca.dialogue.DialogueFonts;
import net.minecraft.network.chat.Component;
import net.minecraft.world.scores.Objective;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 计分板标题（仅在侧边栏与 Tab 列表渲染期翻译，不影响 Wynntils 读取原始标题）。 */
@Mixin(Objective.class)
public abstract class ObjectiveMixin {
    @Inject(method = "getDisplayName", at = @At("RETURN"), cancellable = true, require = 0)
    private void lingua$title(CallbackInfoReturnable<Component> cir) {
        if ((!HudRenderScope.inSidebar() && !HudRenderScope.inTabList())
                || !TextTranslator.tabBossEnabled(true)) {
            return;
        }
        Component original = cir.getReturnValue();
        if (original == null || DialogueFonts.isLayoutLockedHudFont(original)) {
            return;
        }
        Component translated = TextTranslator.safeHud(original);
        if (translated != original) {
            cir.setReturnValue(translated);
        }
    }
}
