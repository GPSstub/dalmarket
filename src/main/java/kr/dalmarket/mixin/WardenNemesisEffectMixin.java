package kr.dalmarket.mixin;

import kr.dalmarket.gameplay.AchievementService;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * [워든 대항마] title passive: completely nullifies Warden's Darkness effect with zero flicker.
 */
@Mixin(LivingEntity.class)
public abstract class WardenNemesisEffectMixin {
	@Inject(method = "canBeAffected", at = @At("HEAD"), cancellable = true)
	private void dalmarket$blockDarknessForWardenNemesis(MobEffectInstance effect, CallbackInfoReturnable<Boolean> cir) {
		if (effect != null
			&& effect.is(MobEffects.DARKNESS)
			&& ((Object) this) instanceof ServerPlayer sp
			&& AchievementService.isWardenNemesisEquipped(sp.getUUID())) {
			cir.setReturnValue(false);
		}
	}
}
