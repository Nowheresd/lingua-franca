package com.linguafranca.mixin;

import com.linguafranca.TextTranslator;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 实体头顶的名字（盔甲架、命名牌、NPC 名牌）。 */
@Mixin(Entity.class)
public abstract class EntityNameMixin {
    @Inject(method = "getDisplayName", at = @At("RETURN"), cancellable = true, require = 0)
    private void lingua$displayName(CallbackInfoReturnable<Component> cir) {
        Component original = cir.getReturnValue();
        Component translated = TextTranslator.safeWorld(original);
        if (translated != original) {
            cir.setReturnValue(translated);
        }
    }

    @Inject(method = "getName", at = @At("RETURN"), cancellable = true, require = 0)
    private void lingua$name(CallbackInfoReturnable<Component> cir) {
        Component original = cir.getReturnValue();
        Component translated = TextTranslator.safeWorld(original);
        if (translated != original) {
            cir.setReturnValue(translated);
        }
    }
}
