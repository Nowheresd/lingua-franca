package com.linguafranca.mixin;

import com.linguafranca.TextTranslator;
import com.linguafranca.dialogue.DialogueFonts;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 实体头顶名牌（盔甲架、怪物、NPC 名牌）——纯渲染层翻译：
 * <ul>
 *   <li>拦截 {@link EntityRenderer#extractNameTags}（{@code final} 方法，覆盖全部实体渲染子类），
 *       仅改写渲染状态 {@code state.nameTag}，绝不篡改 {@code Entity.getName}/{@code getDisplayName} 数据模型，
 *       彻底避免干扰 Wynntils 怪物/Boss/NPC 追踪与其它客户端模组；</li>
 *   <li>自动跳过真实玩家实体（{@link Player}）与自定义画布字体，仅对视野内实际展示的名牌生效。</li>
 * </ul>
 */
@Mixin(EntityRenderer.class)
public abstract class EntityNameMixin {
    @Inject(
            method = "extractNameTags(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/entity/state/EntityRenderState;FDD)V",
            at = @At("RETURN"),
            require = 0
    )
    private void lingua$translateNameTag(
            Entity entity,
            EntityRenderState state,
            float partialTick,
            double nameTagDistance,
            double belowNameDistance,
            CallbackInfo ci
    ) {
        if (entity == null || state == null || state.nameTag == null) {
            return;
        }
        if (entity instanceof Player player) {
            TextTranslator.learnPlayerEntity(player);
            return;
        }
        if (!TextTranslator.textDisplayEnabled()
                || DialogueFonts.isLayoutLockedHudFont(state.nameTag)
                || TextTranslator.shouldSkipEntityNametag(entity, state.nameTag)) {
            return;
        }
        try {
            Component translated = TextTranslator.safeWorld(state.nameTag);
            if (translated != null && translated != state.nameTag) {
                state.nameTag = translated;
            }
        } catch (Throwable ignored) {
        }
    }
}
