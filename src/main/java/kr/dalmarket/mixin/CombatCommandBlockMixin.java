package kr.dalmarket.mixin;

import com.mojang.brigadier.ParseResults;
import kr.dalmarket.runtime.ServerHudManager;
import kr.dalmarket.social.CombatTagService;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Blocks all non-chat commands (including external mods like YATPA /tpa, /tpaccept, /back)
 * while a non-OP player is tagged in PvP combat.
 */
@Mixin(Commands.class)
public abstract class CombatCommandBlockMixin {
	@Inject(method = "performCommand", at = @At("HEAD"), cancellable = true)
	private void dalmarket$blockCommandsInPvpCombat(ParseResults<CommandSourceStack> parseResults, String command, CallbackInfo ci) {
		CombatTagService combat = CombatTagService.INSTANCE;
		if (combat == null || parseResults == null) return;
		CommandSourceStack source = parseResults.getContext().getSource();
		if (source == null || !(source.getEntity() instanceof ServerPlayer player)) return;
		if (ServerHudManager.isAdmin(player)) return;
		if (!combat.isInCombat(player.getUUID())) return;
		if (!CombatTagService.isCommandBlockedInCombat(command)) return;

		long rem = combat.remainingSeconds(player.getUUID());
		player.sendSystemMessage(Component.literal("✖ 전투 중에는 이동 명령어를 사용할 수 없습니다! (남은 시간: " + rem + "초)")
			.withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
		ci.cancel();
	}
}
