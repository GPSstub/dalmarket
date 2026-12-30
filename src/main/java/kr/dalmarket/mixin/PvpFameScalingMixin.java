package kr.dalmarket.mixin;

import kr.dalmarket.economy.BountyService;
import kr.dalmarket.gameplay.AchievementService;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.warden.Warden;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Applies:
 *  1. PvP-only attack/defense fame scaling inside LivingEntity.hurtServer
 *  2. [워든 대항마] title passive: 5x damage against Warden
 * Skips self-damage, non-positive damage, and BYPASSES_INVULNERABILITY sources (/kill, void).
 */
@Mixin(LivingEntity.class)
public abstract class PvpFameScalingMixin {
	@ModifyVariable(method = "hurtServer", at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private float dalmarket$scalePvpFameDamage(float amount, ServerLevel level, DamageSource source) {
		if (amount <= 0.0f || source == null || source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
			return amount;
		}
		if (((Object) this) instanceof Warden && source.getEntity() instanceof ServerPlayer attacker) {
			if (AchievementService.isWardenNemesisEquipped(attacker.getUUID())) {
				return amount * AchievementService.WARDEN_NEMESIS_DAMAGE_MULT;
			}
			return amount;
		}
		if (((Object) this) instanceof ServerPlayer victim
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
