package com.linguafranca.mixin;

import com.linguafranca.gui.LinguaConfigScreen;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 按 J 打开翻译设置。
 * 键码取的是 KeyEvent#keycode()（字母键这里等于小写 ASCII），
 * 并且只在没有打开任何界面时生效，避免聊天里打 j 被误触发。
 */
@Mixin(KeyboardHandler.class)
public abstract class KeyOpenMixin {
    private static final int KEY_J_LOWER = 106;
    private static final int KEY_J_UPPER = 74;
    private static final int GLFW_PRESS = 1;
    private static long lastOpen;

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true, require = 0)
    private void lingua$key(long window, int action, net.minecraft.client.input.KeyEvent event, CallbackInfo ci) {
        if (action != GLFW_PRESS || event == null) {
            return;
        }
        int code = event.keycode();
        if (code != KEY_J_LOWER && code != KEY_J_UPPER) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || (mc.gui != null && mc.gui.screen() != null)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastOpen < 400L) {
            return;
        }
        lastOpen = now;
        mc.setScreenAndShow(new LinguaConfigScreen());
        ci.cancel();
    }
}
