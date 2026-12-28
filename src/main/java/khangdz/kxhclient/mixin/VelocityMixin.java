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
 * Remembers the player's velocity before a velocity or explosion packet is applied and puts it back
 * afterwards. Effects such as explosion sound and particles still happen. HEAD first runs on the
 * network thread, which is skipped; TAIL is only reached on the client thread.
 */
@Mixin(ClientPlayNetworkHandler.class)
public abstract class VelocityMixin {
    @Unique
    private Vec3d kxhclient$velocity;

    @Unique
    private void kxhclient$remember() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!client.isOnThread()) return;
        kxhclient$velocity = client.player != null && KxhClient.antiKnockback() ? client.player.getVelocity() : null;
    }

    @Unique
    private void kxhclient$restore() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (kxhclient$velocity != null && client.player != null) client.player.setVelocity(kxhclient$velocity);
        kxhclient$velocity = null;
    }

    @Inject(method = "onEntityVelocityUpdate", at = @At("HEAD"))
    private void kxhclient$beforeVelocity(EntityVelocityUpdateS2CPacket packet, CallbackInfo info) {
        kxhclient$remember();
    }

    @Inject(method = "onEntityVelocityUpdate", at = @At("TAIL"))
    private void kxhclient$afterVelocity(EntityVelocityUpdateS2CPacket packet, CallbackInfo info) {
        kxhclient$restore();
    }

    @Inject(method = "onExplosion", at = @At("HEAD"))
    private void kxhclient$beforeExplosion(ExplosionS2CPacket packet, CallbackInfo info) {
        kxhclient$remember();
    }

    @Inject(method = "onExplosion", at = @At("TAIL"))
    private void kxhclient$afterExplosion(ExplosionS2CPacket packet, CallbackInfo info) {
        kxhclient$restore();
    }
}
