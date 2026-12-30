package kr.dalmarket.mixin;
import net.minecraft.world.entity.Display;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;
@Mixin(Display.TextDisplay.class)
public interface TextDisplayInvoker {
    @Invoker("setFlags") void dalmarket$flags(byte value);
    @Invoker("setBackgroundColor") void dalmarket$background(int value);
    @Invoker("setText") void dalmarket$text(Component value);
}
