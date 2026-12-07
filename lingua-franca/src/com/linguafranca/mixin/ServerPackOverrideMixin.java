package com.linguafranca.mixin;

import com.linguafranca.ServerPackOverride;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.repository.PackRepository;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PackRepository.class)
public abstract class ServerPackOverrideMixin {
    @Inject(method = "openAllSelected", at = @At("RETURN"), cancellable = true, require = 0)
    private void lingua$prioritizeOverridePacks(CallbackInfoReturnable<List<PackResources>> cir) {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.getResourcePackRepository() != (Object) this) {
                return;
            }
            List<PackResources> original = cir.getReturnValue();
            List<PackResources> updated = ServerPackOverride.apply(original);
            if (updated != original) {
                cir.setReturnValue(updated);
            }
        } catch (Throwable ignored) {
        }
    }
}
