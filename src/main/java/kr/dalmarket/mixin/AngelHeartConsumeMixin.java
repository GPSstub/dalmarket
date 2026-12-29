package kr.dalmarket.mixin;

import kr.dalmarket.gameplay.AngelHeartService;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Triggers permanent +1 heart when a player finishes eating an Angel Heart (천사의 심장).
 */
@Mixin(LivingEntity.class)
public abstract class AngelHeartConsumeMixin {
	@Shadow
	protected ItemStack useItem;

	@Inject(method = "completeUsingItem", at = @At("HEAD"))
	private void dalmarket$onConsumeAngelHeart(CallbackInfo ci) {
		if ((Object) this instanceof ServerPlayer sp && AngelHeartService.INSTANCE != null) {
			if (AngelHeartService.isAngelHeart(this.useItem)) {
				AngelHeartService.INSTANCE.onConsumeAngelHeart(sp);
			}
		}
	}
}
