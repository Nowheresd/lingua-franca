package com.linguafranca.mixin;

import com.linguafranca.SignTranslator;
import java.util.List;
import java.util.function.Function;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.block.entity.SignText;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 仅在 {@link SignText#getRenderMessages} 渲染层返回整牌翻译后的序列：
 * 不改写 {@code messages}（木牌编辑/序列化/点击命令安全），且不受原版首帧永久缓存英文的限制。
 */
@Mixin(SignText.class)
public abstract class SignTextMixin {
    @Shadow
    public abstract List<Component> getMessages(boolean filtered);

    @Inject(method = "getRenderMessages", at = @At("HEAD"), cancellable = true, require = 0)
    private void lingua$renderMessages(
            boolean filtered,
            Function<Component, FormattedCharSequence> converter,
            CallbackInfoReturnable<FormattedCharSequence[]> cir
    ) {
        FormattedCharSequence[] translated = SignTranslator.getTranslatedRenderMessages(
                (SignText) (Object) this, filtered, this.getMessages(filtered), converter);
        if (translated != null) {
            cir.setReturnValue(translated);
        }
    }
}
