package khangdz.kxhclient.module.world;

import khangdz.kxhclient.module.Category;
import khangdz.kxhclient.module.Module;
import net.minecraft.client.MinecraftClient;

/** The same as holding the left mouse button: vanilla does all of the breaking. */
public final class AutoMine extends Module {
    private boolean holding;

    public AutoMine() {
        super("auto_mine", "Auto Mine", "Holds the attack button for you", Category.WORLD);
    }

    public boolean isHolding() { return holding; }

    @Override public boolean persistsEnabled() { return false; }
    @Override protected void onDisable() { release(); }
    @Override public void onWorldChange() { setEnabled(false); }

    private void release() {
        if (!holding) return;
        MinecraftClient.getInstance().options.attackKey.setPressed(false);
        holding = false;
    }

    @Override
    public void tick(MinecraftClient client) {
        if (client.currentScreen != null || !client.isWindowFocused() || !client.player.isAlive()
                || client.player.isSpectator()) {
            release();
            return;
        }
        client.options.attackKey.setPressed(true);
        holding = true;
    }
}
