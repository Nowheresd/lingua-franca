package com.linguafranca.mixin;

import com.linguafranca.TextTranslator;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 只翻物品名。Lore 在 tooltip 客户端组件那一层翻（TooltipTextMixin），不碰列表。 */
@Mixin(ItemStack.class)
public abstract class ItemStackMixin {
    @Inject(method = "getHoverName", at = @At("RETURN"), cancellable = true, require = 0)
    private void lingua$hoverName(CallbackInfoReturnable<Component> cir) {
        if (TextTranslator.autoTranslationSuppressed() || !TextTranslator.itemNameEnabled()) {
            return;
        }
        Component original = cir.getReturnValue();
        ItemStack self = (ItemStack) (Object) this;
        boolean isPlayerHead = self.is(Items.PLAYER_HEAD);
        String profileName = null;
        if (isPlayerHead) {
            ResolvableProfile profile = self.get(DataComponents.PROFILE);
            if (profile != null) {
                profileName = profile.name().orElse(null);
                if (profileName == null && profile.partialProfile() != null) {
                    profileName = profile.partialProfile().name();
                }
            }
        }
        if (TextTranslator.shouldSkipPlayerHeadName(isPlayerHead, profileName, original)) {
            return;
        }
        Component translated = TextTranslator.safeTooltip(original);
        if (translated != original) {
            cir.setReturnValue(translated);
        }
    }
}
