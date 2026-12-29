package kr.dalmarket.mixin;

import kr.dalmarket.economy.BountyService;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Applies PvP-only attack/defense fame scaling inside LivingEntity.hurtServer.
 * Skips mob damage, self-damage, non-positive damage, and BYPASSES_INVULNERABILITY sources (/kill, void).
 */
@Mixin(LivingEntity.class)
public abstract class PvpFameScalingMixin {
	@ModifyVariable(method = "hurtServer", at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private float dalmarket$scalePvpFameDamage(float amount, ServerLevel level, DamageSource source) {
		if (amount > 0.0f
			&& ((Object) this) instanceof ServerPlayer victim
			&& source != null
			&& !source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)
			&& source.getEntity() instanceof ServerPlayer attacker
			&& !attacker.getUUID().equals(victim.getUUID())) {
			BountyService service = BountyService.INSTANCE;
			if (service != null) {
				return service.scalePvpDamage(attacker.getUUID(), victim.getUUID(), amount);
			}
		}
		return amount;
	}
}
