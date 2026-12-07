package com.linguafranca.mixin;

import com.linguafranca.SignTranslator;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.AbstractSignRenderer;
import net.minecraft.client.renderer.blockentity.state.SignRenderState;
import net.minecraft.world.level.block.entity.SignText;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在 {@link AbstractSignRenderer#submitSignText} 传入精确木牌行宽（普通 90px / 悬挂 60px）
 * 与 {@link Font}，并在译文极少数超宽时居中微缩避免裁字。
 */
@Mixin(AbstractSignRenderer.class)
public abstract class SignRendererMixin {
    private static final String SUBMIT_SIGN_TEXT =
            "submitSignText(Lnet/minecraft/client/renderer/blockentity/state/SignRenderState;"
                    + "Lcom/mojang/blaze3d/vertex/PoseStack;"
                    + "Lnet/minecraft/client/renderer/SubmitNodeCollector;"
                    + "Lnet/minecraft/world/level/block/entity/SignText;)V";
    private static final String GET_RENDER_MESSAGES =
            "Lnet/minecraft/world/level/block/entity/SignText;getRenderMessages("
                    + "ZLjava/util/function/Function;)[Lnet/minecraft/util/FormattedCharSequence;";

    @Shadow
    @Final
    private Font font;

    @Inject(method = SUBMIT_SIGN_TEXT, at = @At("HEAD"), require = 0)
    private void lingua$beforeSign(SignRenderState state, PoseStack poseStack,
                                   SubmitNodeCollector collector, SignText signText, CallbackInfo ci) {
        if (state != null) {
            SignTranslator.enterSign(this.font, state.maxTextLineWidth);
        }
    }

    @Inject(method = SUBMIT_SIGN_TEXT,
            at = @At(value = "INVOKE", target = GET_RENDER_MESSAGES, shift = At.Shift.AFTER),
            require = 0)
    private void lingua$applySignScale(SignRenderState state, PoseStack poseStack,
                                       SubmitNodeCollector collector, SignText signText, CallbackInfo ci) {
        float scale = SignTranslator.consumePendingScale();
        if (scale < 0.999f && poseStack != null) {
            poseStack.pushPose();
            poseStack.scale(scale, scale, 1.0f);
            SignTranslator.markScaledPushed();
        }
    }

    @Inject(method = SUBMIT_SIGN_TEXT, at = @At("RETURN"), require = 0)
    private void lingua$afterSign(SignRenderState state, PoseStack poseStack,
                                  SubmitNodeCollector collector, SignText signText, CallbackInfo ci) {
        if (SignTranslator.consumeScaledPushed() && poseStack != null) {
            poseStack.popPose();
        }
        SignTranslator.exitSign();
    }
}
