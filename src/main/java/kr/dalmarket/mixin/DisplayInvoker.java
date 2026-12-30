package kr.dalmarket.mixin;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;
@Mixin(Display.class)
public interface DisplayInvoker {
    @Invoker("setBillboardConstraints") void dalmarket$billboard(Display.BillboardConstraints value);
    @Invoker("setPosRotInterpolationDuration") void dalmarket$interpolation(int value);
}
