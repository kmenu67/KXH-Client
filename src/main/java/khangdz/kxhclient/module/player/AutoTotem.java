package khangdz.kxhclient.module.player;

import khangdz.kxhclient.module.Category;
import khangdz.kxhclient.module.Module;
import khangdz.kxhclient.setting.NumberSetting;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.item.Items;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;

/**
 * Keeps a Totem of Undying in the offhand.
 *
 * A swap is sent only when the offhand is empty of totems. Until the server answers it, nothing
 * else is sent: the client shows a swap at once, but the server may still refuse it, so the only
 * proof is the inventory sync the server sends after each change. If no sync comes in time, or
 * the offhand is still empty after one, the swap is retried with a growing pause, capped, so a
 * refused swap cannot turn into a loop.
 *
 * Search order: hotbar slots first, then the main inventory.
 */
public final class AutoTotem extends Module {
    private static final int OFFHAND_BUTTON = 40;
    private static final int MAX_BACKOFF = 20;

    private final NumberSetting health = add(new NumberSetting("health", "Equip at health", 20, 1, 20, 1));
    private final NumberSetting delay = add(new NumberSetting("delay", "Delay (ticks)", 0, 0, 20, 1));

    private long ticks;
    /** Tick before which no new swap is sent. */
    private long nextTry;
    /** Tick the awaited server sync is given up at. Non-zero means a swap is in flight. */
    private long awaitingUntil;
    private int failures;
    private int wait;
    private ClientPlayerEntity owner;

    public AutoTotem() {
        super("auto_totem", "Auto Totem", "Keeps a Totem of Undying in your offhand", Category.PLAYER);
    }

    /** True while a swap is waiting for the server, so other modules should leave the inventory alone. */
    public boolean isBusy() { return isEnabled() && awaitingUntil != 0; }

    @Override protected void onEnable() { onWorldChange(); }

    @Override protected void onDisable() { onWorldChange(); }

    @Override
    public void onWorldChange() {
        ticks = 0;
        nextTry = 0;
        awaitingUntil = 0;
        failures = 0;
        wait = 0;
        owner = null;
    }

    @Override
    public void tick(MinecraftClient client) {
        ticks++;
        if (client.player != owner) { // joined, respawned, or a new world
            onWorldChange();
            owner = client.player;
        }
        if (awaitingUntil != 0 && ticks >= awaitingUntil) { // no sync came back in time
            awaitingUntil = 0;
            failures++;
        }
        if (wait > 0) {
            wait--;
            return;
        }
        equip(client);
    }

    /** A totem was used up. The offhand is checked again right away rather than waiting for a sync. */
    public void onTotemPop(MinecraftClient client) {
        if (!isEnabled()) return;
        wait = delay.intValue();
        if (wait == 0) equip(client);
    }

    /** The server sent an inventory update, which settles any swap that was waiting for it. */
    public void onInventoryPacket(MinecraftClient client) {
        if (!isEnabled()) return;
        if (awaitingUntil != 0) {
            awaitingUntil = 0;
            if (client.player != null && client.player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
                failures = 0; // confirmed
            } else {
                failures++; // the server sent the state back and the offhand is still empty
            }
        }
        if (wait == 0) equip(client);
    }

    private void equip(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.interactionManager == null) return;
        if (awaitingUntil != 0 || ticks < nextTry) return;
        if (!player.isAlive() || player.isSpectator() || player.isCreative()) return;
        if (player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
            failures = 0;
            return; // already right: never touch a valid offhand totem
        }
        if (player.getHealth() > health.get()) return;
        Screen screen = client.currentScreen;
        if (screen != null && !(screen instanceof HandledScreen<?>)) return; // chat, options, etc.

        ScreenHandler handler = player.currentScreenHandler;
        Slot source = findTotem(handler, player);
        if (source == null) return;

        client.interactionManager.clickSlot(handler.syncId, source.id, OFFHAND_BUTTON, SlotActionType.SWAP, player);
        awaitingUntil = ticks + roundTrip(client) + 4;
        nextTry = ticks + Math.min(failures, MAX_BACKOFF);
    }

    /** Hotbar (inventory index 0-8) before the main inventory (9-35). Armor and offhand are never used. */
    private static Slot findTotem(ScreenHandler handler, ClientPlayerEntity player) {
        Slot main = null;
        for (Slot slot : handler.slots) {
            if (slot.inventory != player.getInventory()) continue;
            int index = slot.getIndex();
            if (index >= 36 || !slot.getStack().isOf(Items.TOTEM_OF_UNDYING)) continue;
            if (index < 9) return slot;
            if (main == null) main = slot;
        }
        return main;
    }

    private static int roundTrip(MinecraftClient client) {
        PlayerListEntry entry = client.getNetworkHandler() == null ? null
                : client.getNetworkHandler().getPlayerListEntry(client.player.getUuid());
        return 2 + (entry == null ? 0 : Math.min(entry.getLatency(), 2000) / 50);
    }
}
