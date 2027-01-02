package khangdz.kxhclient.module.player;

import khangdz.kxhclient.module.Category;
import khangdz.kxhclient.module.Module;
import khangdz.kxhclient.setting.NumberSetting;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;

/**
 * Keeps a Totem of Undying in the offhand. Restored from KXH 1.1.5: one swap at a time, and nothing
 * else is sent until the swap has had time to reach the server or a totem pop is reported.
 * Offhand only; the main hand is never used as a backup.
 */
public final class AutoTotem extends Module {
    private static final int OFFHAND_BUTTON = 40;
    private static final int STORAGE_SIZE = 36;

    private final NumberSetting health = add(new NumberSetting("health", "Equip at health", 20, 1, 20, 1));
    private final NumberSetting delay = add(new NumberSetting("delay", "Delay (ticks)", 0, 0, 20, 1));

    private long ticks;
    private long lockedUntil;
    private int wait;
    private ClientPlayerEntity owner;

    public AutoTotem() {
        super("auto_totem", "Auto Totem", "Keeps a Totem of Undying in your offhand", Category.PLAYER);
    }

    /** True while a swap may still be travelling to the server. */
    public boolean isBusy() { return isEnabled() && ticks < lockedUntil; }

    @Override protected void onEnable() { onWorldChange(); }

    @Override protected void onDisable() { onWorldChange(); }

    @Override
    public void onWorldChange() {
        wait = 0;
        lockedUntil = 0;
        owner = null;
    }

    @Override
    public void tick(MinecraftClient client) {
        ticks++;
        if (client.player != owner) { // joined or respawned
            onWorldChange();
            owner = client.player;
        }
        if (wait > 0) {
            wait--;
            return;
        }
        equip(client);
    }

    /** The server has just consumed a totem, so it has applied everything sent before it. */
    public void onTotemPop(MinecraftClient client) {
        if (!isEnabled() || client.player == null) return;
        // Vanilla uses the main hand first; that pop does not prove the offhand swap has arrived.
        if (client.player.getMainHandStack().isOf(Items.TOTEM_OF_UNDYING)) return;
        lockedUntil = 0;
        wait = delay.intValue();
    }

    /** Called on the client thread after the server changed inventory contents. */
    public void onInventoryPacket(MinecraftClient client) {
        if (isEnabled() && wait == 0) equip(client);
    }

    private void equip(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.interactionManager == null || ticks < lockedUntil) return;
        if (!player.isAlive() || player.isSpectator() || player.isCreative()) return;
        // The offhand is checked on the real stack every time, never assumed from an earlier swap.
        if (player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING) || player.getHealth() > health.get()) return;

        ScreenHandler handler = player.currentScreenHandler;
        Slot source = null;
        for (Slot slot : handler.slots) {
            if (slot.inventory != player.getInventory() || slot.getIndex() >= STORAGE_SIZE) continue;
            if (slot.getStack().isOf(Items.TOTEM_OF_UNDYING)) {
                source = slot;
                break;
            }
        }
        if (source == null) return;
        lockedUntil = ticks + roundTripTicks(client);
        client.interactionManager.clickSlot(handler.syncId, source.id, OFFHAND_BUTTON, SlotActionType.SWAP, player);
    }

    private static int roundTripTicks(MinecraftClient client) {
        var entry = client.getNetworkHandler().getPlayerListEntry(client.player.getUuid());
        return 3 + (entry == null ? 0 : Math.min(entry.getLatency(), 2000) / 50);
    }
}
