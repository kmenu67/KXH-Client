package khangdz.kxhclient.module.visual;

import khangdz.kxhclient.module.Category;
import khangdz.kxhclient.module.Module;
import khangdz.kxhclient.setting.BoolSetting;
import khangdz.kxhclient.setting.NumberSetting;
import khangdz.kxhclient.util.Friends;
import khangdz.kxhclient.util.Projector;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Vec3d;

import java.util.HashMap;
import java.util.Map;

/** Larger player labels with health and distance, visible through walls. */
public final class Nametags extends Module {
    private final BoolSetting health = add(new BoolSetting("health", "Health", true));
    private final BoolSetting distance = add(new BoolSetting("show_distance", "Distance", true));
    private final NumberSetting scale = add(new NumberSetting("scale", "Size", 1.0, 0.5, 2.0, 0.1));
    private final Projector projector = new Projector();

    private record Label(int key, String text, int width) { }

    /** Built again only when what it shows changes. */
    private final Map<Integer, Label> labels = new HashMap<>();

    public Nametags() {
        super("nametags", "Nametags", "Shows names and health of players", Category.VISUAL);
    }

    @Override protected void onDisable() { labels.clear(); }
    @Override public void onWorldChange() { labels.clear(); }

    @Override
    public void render(MinecraftClient client, DrawContext context, float tickDelta) {
        if (!projector.prepare(client, context, tickDelta)) return;
        for (PlayerEntity other : client.world.getPlayers()) {
            if (other == client.player || !other.isAlive() || other.isSpectator()) continue;
            Vec3d pos = other.getLerpedPos(tickDelta);
            if (!projector.project(pos.x, pos.y + other.getHeight() + 0.5, pos.z)) continue;
            String name = other.getName().getString();
            int hp = health.get() ? (int) Math.ceil(other.getHealth()) : -1;
            int away = distance.get() ? (int) client.player.distanceTo(other) : -1;
            int key = (name.hashCode() * 31 + hp) * 31 + away;
            Label label = labels.get(other.getId());
            if (label == null || label.key() != key) {
                String text = name + (hp >= 0 ? "  " + hp + " HP" : "") + (away >= 0 ? "  " + away + "m" : "");
                label = new Label(key, text, client.textRenderer.getWidth(text));
                labels.put(other.getId(), label);
            }
            String text = label.text();
            int width = label.width();
            var matrices = context.getMatrices();
            matrices.pushMatrix();
            matrices.translate(projector.screenX(), projector.screenY());
            matrices.scale((float) scale.get(), (float) scale.get());
            context.fill(-width / 2 - 2, -11, width / 2 + 2, 0, 0x90000000);
            context.drawText(client.textRenderer, text, -width / 2, -9,
                    Friends.contains(name) ? 0xFF40FF70 : 0xFFFFFFFF, true);
            matrices.popMatrix();
        }
    }
}
