package khangdz.kxhclient.mixin;

import net.minecraft.client.network.PendingUpdateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(PendingUpdateManager.class)
public interface PendingUpdateManagerAccessor {
    @Invoker("getSequence")
    int kxhclient$sequence();
}
