package kr.dalmarket.mixin;

import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** MC-311474: suppress only the false-positive INFO spam; preserve block resend and real errors. */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class SupportBlockLogMixin {
    @Redirect(method = "forceSendPlayerSupportBlocks", at = @At(value = "INVOKE",
        target = "Lorg/slf4j/Logger;info(Ljava/lang/String;Ljava/lang/Object;)V"), require = 0)
    private void dalmarket$quietSupportBlockLog(Logger logger, String format, Object arg) {
        if ("Player {} standing on air - force-sending blocks below".equals(format)) logger.debug(format, arg);
        else logger.info(format, arg);
    }
}
