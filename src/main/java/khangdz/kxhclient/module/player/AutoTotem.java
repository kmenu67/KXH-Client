package khangdz.kxhclient.module.player;

import khangdz.kxhclient.module.Category;
import khangdz.kxhclient.module.Module;
import khangdz.kxhclient.setting.BoolSetting;
import khangdz.kxhclient.setting.NumberSetting;
import khangdz.kxhclient.util.Lang;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Items;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;

/**
 * One swap at a time. The client shows a swap at once, long before the server has applied it, so a
 * second swap from the same slot during that window would move the totem back out on the server.
 * After a swap nothing else is sent until the round trip has passed or the server reports a totem pop.
 */
public final class AutoTotem extends Module {
    private static final int OFFHAND_BUTTON = 40;
    private static final int STORAGE_SIZE = 36;

    private final NumberSetting health = add(new NumberSetting("health", "Equip at health", 20, 1, 20, 1));
    private final NumberSetting delay = add(new NumberSetting("delay", "Delay (ticks)", 0, 0, 20, 1));
    private final BoolSetting backup = add(new BoolSetting("hand_backup", "Totem in main hand too", false));
    private final NumberSetting backupHealth =
            add(new NumberSetting("hand_health", "Main hand at health", 12, 1, 20, 1));

    private final BoolSetting surrounded =
            add(new BoolSetting("surrounded", "Main hand vs 2+ mobs", true));
    private final BoolSetting messages = add(new BoolSetting("messages", "Status messages", false));

    private long ticks;
    private boolean unconfirmed;
    private boolean warnedEmpty;
    private long lockedUntil;
    private int wait;
    private int previousSlot = -1;
    private int nearby;
    private boolean holding;
    private ClientPlayerEntity owner;

    public AutoTotem() {
        super("auto_totem", "Auto Totem", "Keeps a Totem of Undying in your offhand", Category.PLAYER);
    }

    /** True while a swap may still be travelling to the server. */
    public boolean isBusy() { return isEnabled() && ticks < lockedUntil; }

    /** True while the selected hotbar slot is being kept on a backup totem. */
    public boolean holdsMainHand() { return isEnabled() && holding; }

    @Override protected void onEnable() { onWorldChange(); }

    @Override
    protected void onDisable() {
        ClientPlayerEntity player = MinecraftClient.getInstance().player;
        if (player != null) releaseHand(player);
        onWorldChange();
    }

    @Override
    public void onWorldChange() {
        wait = 0;
        lockedUntil = 0;
        previousSlot = -1;
        holding = false;
        nearby = 0;
        unconfirmed = false;
        warnedEmpty = false;
        owner = null;
    }

    @Override
    public void tick(MinecraftClient client) {
        ticks++;
        if (client.player != owner) { // joined or respawned
            onWorldChange();
            owner = client.player;
        }
        keepBackup(client.player);
        verify(client);
        if (wait > 0) {
            wait--;
            return;
        }
        equip(client, false);
    }

    /** The server has just consumed a totem, so it has applied everything sent before it. */
    public void onTotemPop(MinecraftClient client) {
        if (!isEnabled() || client.player == null) return;
        // Vanilla uses the main hand first; that pop does not prove the offhand swap has arrived.
        if (client.player.getMainHandStack().isOf(Items.TOTEM_OF_UNDYING)) return;
        lockedUntil = 0;
        unconfirmed = false;
        wait = delay.intValue();
        // The offhand is already empty on the server, although the inventory update has not arrived.
        if (wait == 0) equip(client, true);
    }

    /** Called on the client thread after the server changed inventory contents. */
    public void onInventoryPacket(MinecraftClient client) {
        if (isEnabled() && wait == 0) equip(client, false);
    }

    /** With popped set, the health and offhand the client still shows are out of date. */
    private void equip(MinecraftClient client, boolean popped) {
        ClientPlayerEntity player = client.player;
        if (player == null || client.interactionManager == null || ticks < lockedUntil) return;
        if (player.isSpectator() || player.isCreative()) return;
        if (!popped && (!player.isAlive() || player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)
                || player.getHealth() > health.get())) return;

        ScreenHandler handler = player.currentScreenHandler;
        int selected = player.getInventory().getSelectedSlot();
        Slot source = null;
        for (Slot slot : handler.slots) {
            if (slot.inventory != player.getInventory() || slot.getIndex() >= STORAGE_SIZE) continue;
            if (!slot.getStack().isOf(Items.TOTEM_OF_UNDYING)) continue;
            source = slot;
            if (!holding || slot.getIndex() != selected) break; // leave the backup totem in hand if possible
        }
        if (source == null) {
            if (!warnedEmpty) say(client, "No Totem left");
            warnedEmpty = true;
            return;
        }
        warnedEmpty = false;
        unconfirmed = true;
        say(client, "Totem swap sent");
        lockedUntil = ticks + roundTripTicks(client);
        client.interactionManager.clickSlot(handler.syncId, source.id, OFFHAND_BUTTON, SlotActionType.SWAP, player);
    }

    /**
     * The server sends nothing back for an accepted swap, only a correction for a rejected one.
     * So the offhand counts as synced once a round trip has passed and it still holds a totem.
     */
    private void verify(MinecraftClient client) {
        if (!unconfirmed || ticks < lockedUntil) return;
        unconfirmed = false;
        say(client, client.player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)
                ? "Offhand synced" : "Swap was corrected, retrying");
    }

    private void say(MinecraftClient client, String text) {
        if (messages.get()) client.inGameHud.setOverlayMessage(Text.literal(Lang.t(text)), false);
    }

    private static int roundTripTicks(MinecraftClient client) {
        var entry = client.getNetworkHandler().getPlayerListEntry(client.player.getUuid());
        return 3 + (entry == null ? 0 : Math.min(entry.getLatency(), 2000) / 50);
    }

    /**
     * A totem in the main hand also saves you, and covers the gap while the offhand is being
     * refilled. It has to be selected before the hit, so it works by health, not by reaction.
     */
    private void keepBackup(ClientPlayerEntity player) {
        boolean needed = player.getHealth() <= backupHealth.get() || surrounded.get() && attackers(player) >= 2;
        if (!backup.get() || !player.isAlive() || !needed) {
            releaseHand(player);
            return;
        }
        PlayerInventory inventory = player.getInventory();
        for (int slot = 0; slot < 9; slot++) {
            if (!inventory.getStack(slot).isOf(Items.TOTEM_OF_UNDYING)) continue;
            if (!holding) previousSlot = inventory.getSelectedSlot();
            holding = true;
            inventory.setSelectedSlot(slot);
            return;
        }
        if (player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) stockHotbar(player);
        releaseHand(player);
    }

    private int attackers(ClientPlayerEntity player) {
        // Checked a few times a second; the result barely changes from tick to tick.
        if (ticks % 5 == 0) {
            nearby = MinecraftClient.getInstance().world.getOtherEntities(player, player.getBoundingBox().expand(5),
                    e -> e instanceof Monster && e.isAlive()).size();
        }
        return nearby;
    }

    /** With no totem in the hotbar, moves one from the inventory into an empty hotbar slot. */
    private void stockHotbar(ClientPlayerEntity player) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!backup.get() || ticks < lockedUntil || client.currentScreen != null) return;
        ScreenHandler handler = player.playerScreenHandler;
        int empty = emptyHotbar(player.getInventory());
        if (player.currentScreenHandler != handler || empty < 0) return;
        for (int slot = 9; slot < STORAGE_SIZE; slot++) { // main inventory in the player's own screen
            if (!handler.getSlot(slot).getStack().isOf(Items.TOTEM_OF_UNDYING)) continue;
            lockedUntil = ticks + roundTripTicks(client);
            client.interactionManager.clickSlot(handler.syncId, slot, empty, SlotActionType.SWAP, player);
            return;
        }
    }

    private static int emptyHotbar(PlayerInventory inventory) {
        for (int slot = 0; slot < 9; slot++) {
            if (inventory.getStack(slot).isEmpty()) return slot;
        }
        return -1;
    }

    private void releaseHand(ClientPlayerEntity player) {
        if (holding && previousSlot >= 0) player.getInventory().setSelectedSlot(previousSlot);
        holding = false;
        previousSlot = -1;
    }
}
