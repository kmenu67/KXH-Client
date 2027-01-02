package khangdz.kxhclient.mixin;

import khangdz.kxhclient.KxhClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.ExplosionS2CPacket;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Anti Knockback.
 *
 * Velocity packets for the local player are cancelled at HEAD, before vanilla's forceMainThread
 * check, so the packet is dropped on whatever thread it arrives on and cannot be applied later.
 * Explosions are handled by saving the player's velocity before the packet and restoring it after;
 * particles and sound still play. The explosion packet's fields are not read (no accessor mapping
 * was verified for them).
 */
@Mixin(ClientPlayNetworkHandler.class)
public abstract class VelocityMixin {
    @Unique
    private Vec3d kxhclient$saved;

    @Inject(method = "onEntityVelocityUpdate", at = @At("HEAD"), cancellable = true)
    private void kxhclient$dropVelocity(EntityVelocityUpdateS2CPacket packet, CallbackInfo info) {
        if (!KxhClient.antiKnockback()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player != null && packet.getEntityId() == client.player.getId()) info.cancel();
    }

    @Inject(method = "onExplosion", at = @At("HEAD"))
    private void kxhclient$saveBeforeExplosion(ExplosionS2CPacket packet, CallbackInfo info) {
        MinecraftClient client = MinecraftClient.getInstance();
        kxhclient$saved = KxhClient.antiKnockback() && client.player != null ? client.player.getVelocity() : null;
    }

    @Inject(method = "onExplosion", at = @At("TAIL"))
    private void kxhclient$restoreAfterExplosion(ExplosionS2CPacket packet, CallbackInfo info) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (kxhclient$saved != null && client.player != null) client.player.setVelocity(kxhclient$saved);
        kxhclient$saved = null;
    }
}
