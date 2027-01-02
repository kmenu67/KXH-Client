package khangdz.kxhclient.module.combat;

import khangdz.kxhclient.module.Category;
import khangdz.kxhclient.module.Module;
import khangdz.kxhclient.module.visual.FreeCam;
import khangdz.kxhclient.setting.BoolSetting;
import khangdz.kxhclient.setting.ColorSetting;
import khangdz.kxhclient.setting.CycleSetting;
import khangdz.kxhclient.setting.NumberSetting;
import khangdz.kxhclient.util.Projector;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.entity.LivingEntity;
import net.minecraft.registry.Registries;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/** Picks a target inside the FOV cone, can turn the camera to it and can attack it. */
public final class Aimbot extends Module {
    private static final int SEGMENTS = 64;
    private static final float[] COS = new float[SEGMENTS + 1];
    private static final float[] SIN = new float[SEGMENTS + 1];

    static {
        for (int i = 0; i <= SEGMENTS; i++) {
            double angle = 2 * Math.PI * i / SEGMENTS;
            COS[i] = (float) Math.cos(angle);
            SIN[i] = (float) Math.sin(angle);
        }
    }

    private final NumberSetting range = add(new NumberSetting("range", "Range", 4.5, 1, 8, 0.5));
    private final NumberSetting fov = add(new NumberSetting("fov", "FOV", 90, 10, 360, 5));
    private final NumberSetting speed = add(new NumberSetting("speed", "Aim speed", 30, 1, 90, 1));
    private final NumberSetting smoothing = add(new NumberSetting("smoothing", "Smoothing", 2, 1, 10, 0.5));
    private final CycleSetting priority = add(new CycleSetting("priority", "Priority", 0,
            "Crosshair", "Distance", "Health"));
    private final BoolSetting showFov = add(new BoolSetting("show_fov", "Show FOV", true));
    private final ColorSetting color = add(new ColorSetting("fov_color", "FOV color", 0xFFFFFF));
    private final NumberSetting opacity = add(new NumberSetting("fov_opacity", "FOV opacity %", 60, 10, 100, 5));
    private final BoolSetting rotate = add(new BoolSetting("rotate", "Rotate camera", true));
    // Targets
    private final BoolSetting hostiles = add(new BoolSetting("hostiles", "Hostile mobs", true));
    private final BoolSetting passives = add(new BoolSetting("passives", "Passive mobs", false));
    private final BoolSetting players = add(new BoolSetting("players", "Players", false));
    private final BoolSetting others = add(new BoolSetting("others", "Other mobs", false));
    private final BoolSetting ignoreNamed = add(new BoolSetting("ignore_named", "Ignore named", false));
    private final BoolSetting ignoreTamed = add(new BoolSetting("ignore_tamed", "Ignore tamed", true));
    // Auto Click
    private final BoolSetting autoClick = add(new BoolSetting("auto_click", "Auto Click", false));
    private final CycleSetting timing = add(new CycleSetting("timing", "Click timing", 0, "Weapon cooldown", "CPS"));
    private final NumberSetting minCps = add(new NumberSetting("min_cps", "Min CPS", 8, 1, 20, 1));
    private final NumberSetting maxCps = add(new NumberSetting("max_cps", "Max CPS", 12, 1, 20, 1));
    private final BoolSetting random = add(new BoolSetting("random", "Random interval", true));
    private final BoolSetting multi = add(new BoolSetting("multi", "Multi Target", false));
    private final NumberSetting maxTargets = add(new NumberSetting("max_targets", "Max targets", 4, 2, 8, 1));
    private final CycleSetting switching = add(new CycleSetting("switching", "Target switching", 0,
            "Every hit", "On death"));
    /** Multi Target turn order: the one hit longest ago is in front. */
    private final List<LivingEntity> group = new ArrayList<>();
    private final BoolSetting clickWhenOff = add(new BoolSetting("click_off", "Click while Aimbot off", false));
    /** What the camera follows. Stays put while Multi Target cycles its hits. */
    private LivingEntity view;
    private final TargetSelector selector =
            new TargetSelector(hostiles, passives, players, others, ignoreNamed, ignoreTamed);
    private final Projector projector = new Projector();
    private LivingEntity target;
    private LivingEntity attacked;
    private long nextClick;
    private boolean attacking;
    private Consumer<String> onKill;

    public Aimbot() {
        super("aimbot", "Aimbot", "Aims at targets and can attack them", Category.COMBAT);
    }

    public void setKillListener(Consumer<String> listener) { onKill = listener; }
    public void nextTick() { selector.nextTick(); }
    /** True while Auto Click has a target in reach. */
    public boolean isAttacking() { return isEnabled() && attacking; }

    @Override protected void onDisable() { onWorldChange(); }

    @Override
    public void onWorldChange() {
        target = null;
        attacked = null;
        attacking = false;
        nextClick = 0;
        group.clear();
        view = null;
        selector.clear();
    }

    @Override
    public void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        attacking = false;
        reportKill();
        // With Free Cam on, the view on screen is not the player's, so the player is left alone.
        if (client.currentScreen != null || !player.isAlive() || player.isSpectator() || FreeCam.active() != null) {
            target = null;
            nextClick = 0;
            return;
        }
        double minDot = Math.cos(Math.toRadians(fov.get() / 2)) - 1.0e-6;
        if (multi.get()) {
            updateGroup(client, minDot);
            target = pickFromGroup();
        } else {
            group.clear();
            // Keep the current target while it still qualifies.
            if (target == null || !qualifies(client, target, minDot)) target = best(client, minDot, null);
        }
        if (rotate.get()) turnToView(player);
        if (autoClick.get()) click(client); // runs with or without a target
    }

    /** Auto Click keeps working with Aimbot switched off, if asked to. */
    public void tickWhenOff(MinecraftClient client) {
        if (!autoClick.get() || !clickWhenOff.get()) return;
        ClientPlayerEntity player = client.player;
        if (client.currentScreen != null || !player.isAlive() || player.isSpectator() || FreeCam.active() != null) {
            nextClick = 0;
            return;
        }
        attacking = false;
        target = null;
        click(client);
    }

    private void turnToView(ClientPlayerEntity player) {
        if (!multi.get() || switching.get() == 1) {
            view = target;
        } else if (view == null || !group.contains(view)) {
            view = null;
            for (LivingEntity member : group) {
                if (view == null || score(player, member) < score(player, view)) view = member;
            }
        }
        if (view != null) Aim.turn(player, view, speed.get(), smoothing.get());
    }

    private double score(ClientPlayerEntity player, LivingEntity living) {
        return switch (priority.get()) {
            case 1 -> player.squaredDistanceTo(living);
            case 2 -> living.getHealth();
            default -> -Aim.alignment(player, living);
        };
    }

    /** The best visible candidate in the cone that is not in the excluded list. */
    private LivingEntity best(MinecraftClient client, double minDot, List<LivingEntity> excluded) {
        ClientPlayerEntity player = client.player;
        LivingEntity found = null;
        double bestScore = Double.MAX_VALUE;
        for (LivingEntity living : selector.candidates(client)) {
            if (!inCone(client, living, minDot) || excluded != null && excluded.contains(living)) continue;
            double score = score(player, living);
            // The raycast is the costly check, so only a new best candidate gets one.
            if (score < bestScore && player.canSee(living)) {
                bestScore = score;
                found = living;
            }
        }
        return found;
    }

    /**
     * Members stay while valid, in range and visible, even after the camera turns to another one
     * and they leave the cone. New ones must appear inside the cone.
     */
    private void updateGroup(MinecraftClient client, double minDot) {
        ClientPlayerEntity player = client.player;
        double max = range.get() * range.get();
        group.removeIf(e -> e.isRemoved() || !selector.isValid(player, e)
                || player.squaredDistanceTo(e) > max || !player.canSee(e));
        while (group.size() > maxTargets.intValue()) group.removeLast();
        while (group.size() < maxTargets.intValue()) {
            LivingEntity next = best(client, minDot, group);
            if (next == null) break;
            group.add(next);
        }
    }

    private LivingEntity pickFromGroup() {
        // "On death" stays on one member until it drops out of the group.
        if (switching.get() == 1 && target != null && group.contains(target)) return target;
        for (LivingEntity member : group) {
            if (member.hurtTime == 0) return member;
        }
        return group.isEmpty() ? null : group.getFirst();
    }

    private boolean inCone(MinecraftClient client, LivingEntity entity, double minDot) {
        ClientPlayerEntity player = client.player;
        return selector.isValid(player, entity)
                && player.squaredDistanceTo(entity) <= range.get() * range.get()
                && Aim.alignment(player, entity) >= minDot;
    }

    private boolean qualifies(MinecraftClient client, LivingEntity entity, double minDot) {
        return inCone(client, entity, minDot) && client.player.canSee(entity);
    }

    /**
     * One click per interval. A target in reach is attacked directly; otherwise it is an ordinary
     * press of the attack key, which swings at whatever is under the crosshair.
     */
    private void click(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        // A held attack button, yours or Auto Mine's, always comes first.
        if (!client.isWindowFocused() || player.isUsingItem() || client.options.attackKey.isPressed()) {
            nextClick = 0;
            return;
        }
        boolean inReach = target != null && inReach(player, target);
        attacking = inReach;
        long now = System.nanoTime();
        if (nextClick != 0 && now < nextClick) return;
        boolean byCooldown = timing.get() == 0;
        if (byCooldown && player.getAttackCooldownProgress(0.5f) < 1.0f) return;
        if (inReach) {
            // Weak or ignored hits also give weak or no knockback, so wait out the immunity.
            if (byCooldown && target.hurtTime > 0) return;
            client.interactionManager.attackEntity(player, target);
            player.swingHand(Hand.MAIN_HAND);
            attacked = target;
            if (group.remove(target)) group.addLast(target); // back of the queue
        } else {
            KeyBinding.onKeyPressed(KeyBindingHelper.getBoundKeyOf(client.options.attackKey));
        }
        double low = Math.min(minCps.get(), maxCps.get()), high = Math.max(minCps.get(), maxCps.get());
        double cps = byCooldown || !random.get() || high <= low ? high
                : ThreadLocalRandom.current().nextDouble(low, high);
        // Count from the planned time, not from this tick, so the average rate is kept.
        long base = nextClick == 0 ? now : Math.max(nextClick, now - 50_000_000L);
        nextClick = base + (long) (1_000_000_000L / cps);
    }

    private boolean inReach(ClientPlayerEntity player, LivingEntity entity) {
        // Spears attack through their own action, so a normal attack would only swing.
        if (Registries.ITEM.getId(player.getMainHandStack().getItem()).getPath().endsWith("_spear")) return false;
        Box box = entity.getBoundingBox();
        Vec3d eye = player.getEyePos();
        double x = eye.x - MathHelper.clamp(eye.x, box.minX, box.maxX);
        double y = eye.y - MathHelper.clamp(eye.y, box.minY, box.maxY);
        double z = eye.z - MathHelper.clamp(eye.z, box.minZ, box.maxZ);
        double reach = player.getEntityInteractionRange();
        return x * x + y * y + z * z <= reach * reach;
    }

    private void reportKill() {
        if (attacked == null) return;
        if (attacked.getHealth() <= 0) {
            if (onKill != null) onKill.accept(attacked.getName().getString());
            attacked = null;
        } else if (attacked.isRemoved()) {
            attacked = null;
        }
    }

    @Override
    public void render(MinecraftClient client, DrawContext context, float tickDelta) {
        double half = fov.get() / 2;
        // A cone of 180 degrees or more covers the whole view, so there is no circle to draw.
        if (!showFov.get() || client.currentScreen != null || FreeCam.active() != null || half >= 90
                || !projector.prepare(client, context, tickDelta)) return;
        // A cone around the view axis projects to a circle of radius focal * tan(half angle).
        float radius = (float) (projector.focal() * Math.tan(Math.toRadians(half)));
        float cx = context.getScaledWindowWidth() / 2f, cy = context.getScaledWindowHeight() / 2f;
        int argb = ((int) Math.round(opacity.get() * 2.55) << 24) | color.get();
        for (int i = 0; i < SEGMENTS; i++) {
            projector.line(context, cx + COS[i] * radius, cy + SIN[i] * radius,
                    cx + COS[i + 1] * radius, cy + SIN[i + 1] * radius, argb);
        }
    }
}
