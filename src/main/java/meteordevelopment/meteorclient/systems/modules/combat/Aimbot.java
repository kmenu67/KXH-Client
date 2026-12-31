/*
 * Added to KXH Client, a fork of Meteor Client (GPL-3.0).
 */

package meteordevelopment.meteorclient.systems.modules.combat;

import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.Renderer2D;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.render.Freecam;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.entity.EntityUtils;
import meteordevelopment.meteorclient.utils.entity.SortPriority;
import meteordevelopment.meteorclient.utils.entity.TargetUtils;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.meteorclient.utils.render.RenderUtils;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.Tameable;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

public class Aimbot extends Module {
    public enum Switching { EveryHit, OnDeath }
    public enum Timing { WeaponCooldown, Cps }

    private final SettingGroup sgTarget = settings.createGroup("Targeting");
    private final SettingGroup sgAim = settings.createGroup("Aim");
    private final SettingGroup sgClick = settings.createGroup("Auto Click");
    private final SettingGroup sgFov = settings.createGroup("FOV");

    private final Setting<Set<EntityType<?>>> entities = sgTarget.add(new EntityTypeListSetting.Builder()
        .name("entities").description("Entities to aim at.").onlyAttackable().defaultValue(EntityType.PLAYER).build());
    private final Setting<SortPriority> priority = sgTarget.add(new EnumSetting.Builder<SortPriority>()
        .name("priority").description("Which target comes first.").defaultValue(SortPriority.ClosestAngle).build());
    private final Setting<Double> range = sgTarget.add(new DoubleSetting.Builder()
        .name("range").description("Target range.").defaultValue(4.5).min(1).sliderMax(8).build());
    private final Setting<Boolean> ignoreNamed = sgTarget.add(new BoolSetting.Builder()
        .name("ignore-named").description("Skip mobs with a name tag.").defaultValue(false).build());
    private final Setting<Boolean> ignoreTamed = sgTarget.add(new BoolSetting.Builder()
        .name("ignore-tamed").description("Skip tamed animals.").defaultValue(true).build());
    private final Setting<Boolean> multi = sgTarget.add(new BoolSetting.Builder()
        .name("multi-target").description("Handle several targets.").defaultValue(false).build());
    private final Setting<Integer> maxTargets = sgTarget.add(new IntSetting.Builder()
        .name("max-targets").description("Targets kept at once.").defaultValue(4).range(2, 8).sliderRange(2, 8)
        .visible(multi::get).build());
    private final Setting<Switching> switching = sgTarget.add(new EnumSetting.Builder<Switching>()
        .name("switching").description("When to change target.").defaultValue(Switching.EveryHit)
        .visible(multi::get).build());

    private final Setting<Boolean> rotate = sgAim.add(new BoolSetting.Builder()
        .name("rotate-camera").description("Turn your view to the target.").defaultValue(true).build());
    private final Setting<Double> speed = sgAim.add(new DoubleSetting.Builder()
        .name("speed").description("Most degrees turned per tick.").defaultValue(30).range(1, 90).sliderRange(1, 90)
        .visible(rotate::get).build());
    private final Setting<Double> smoothing = sgAim.add(new DoubleSetting.Builder()
        .name("smoothing").description("Higher is smoother.").defaultValue(2).range(1, 10).sliderRange(1, 10)
        .visible(rotate::get).build());

    private final Setting<Boolean> autoClick = sgClick.add(new BoolSetting.Builder()
        .name("auto-click").description("Click even without a target.").defaultValue(false).build());
    private final Setting<Timing> timing = sgClick.add(new EnumSetting.Builder<Timing>()
        .name("timing").description("Wait for weapon cooldown or follow CPS.").defaultValue(Timing.WeaponCooldown)
        .visible(autoClick::get).build());
    private final Setting<Integer> minCps = sgClick.add(new IntSetting.Builder()
        .name("min-cps").description("Lowest clicks per second.").defaultValue(8).range(1, 20).sliderRange(1, 20)
        .visible(autoClick::get).build());
    private final Setting<Integer> maxCps = sgClick.add(new IntSetting.Builder()
        .name("max-cps").description("Highest clicks per second.").defaultValue(12).range(1, 20).sliderRange(1, 20)
        .visible(autoClick::get).build());
    private final Setting<Boolean> randomInterval = sgClick.add(new BoolSetting.Builder()
        .name("random-interval").description("Vary the CPS between min and max.").defaultValue(true)
        .visible(autoClick::get).build());

    private final Setting<Double> fov = sgFov.add(new DoubleSetting.Builder()
        .name("fov").description("Cone in which targets are found.").defaultValue(90).range(10, 360)
        .sliderRange(10, 360).build());
    private final Setting<Boolean> showFov = sgFov.add(new BoolSetting.Builder()
        .name("show-fov").description("Draw the FOV circle.").defaultValue(true).build());
    private final Setting<SettingColor> fovColor = sgFov.add(new ColorSetting.Builder()
        .name("fov-color").description("Color of the circle.").defaultValue(new SettingColor(255, 255, 255, 150))
        .visible(showFov::get).build());

    private final List<Entity> found = new ArrayList<>();
    private final List<LivingEntity> group = new ArrayList<>();
    private LivingEntity target, view;
    private long nextClick;

    public Aimbot() {
        super(Categories.Combat, "aimbot", "Aims at targets and can attack them.");
    }

    @Override
    public void onDeactivate() {
        reset();
    }

    private void reset() {
        group.clear();
        found.clear();
        target = null;
        view = null;
        nextClick = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.world == null || !mc.player.isAlive() || mc.player.isSpectator()
            || mc.currentScreen != null || Modules.get().isActive(Freecam.class)) {
            reset();
            return;
        }

        if (multi.get()) {
            updateGroup();
            target = pickFromGroup();
        } else {
            group.clear();
            if (target == null || !isValid(target) || !inCone(target)) target = first();
        }

        if (rotate.get()) turnToView();
        if (autoClick.get()) click();
    }

    private boolean isValid(LivingEntity entity) {
        if (entity == mc.player || entity.isRemoved() || !entity.isAlive() || entity.isDead()) return false;
        if (!entities.get().contains(entity.getType()) || entity.isInvisible()) return false;
        if (ignoreNamed.get() && entity.hasCustomName()) return false;
        if (ignoreTamed.get() && entity instanceof Tameable tameable && tameable.getOwner() != null) return false;
        if (entity instanceof PlayerEntity player) {
            if (player.isCreative() || player.isSpectator() || !Friends.get().shouldAttack(player)) return false;
            if (mc.player.isTeammate(player)) return false;
        }
        return PlayerUtils.isWithin(entity, range.get()) && PlayerUtils.canSeeEntity(entity);
    }

    private boolean inCone(LivingEntity entity) {
        Vec3d to = entity.getBoundingBox().getCenter().subtract(mc.player.getEyePos()).normalize();
        return mc.player.getRotationVec(1).dotProduct(to) >= Math.cos(Math.toRadians(fov.get() / 2)) - 1.0e-6;
    }

    private LivingEntity first() {
        TargetUtils.getList(found, e -> e instanceof LivingEntity living && isValid(living) && inCone(living),
            priority.get(), 1);
        return found.isEmpty() ? null : (LivingEntity) found.getFirst();
    }

    /** Members stay while valid, even after the camera turns away; new ones must be inside the cone. */
    private void updateGroup() {
        group.removeIf(e -> !isValid(e));
        while (group.size() > maxTargets.get()) group.removeLast();
        if (group.size() >= maxTargets.get()) return;
        TargetUtils.getList(found, e -> e instanceof LivingEntity living && !group.contains(living)
            && isValid(living) && inCone(living), priority.get(), maxTargets.get() - group.size());
        for (Entity entity : found) group.add((LivingEntity) entity);
    }

    private LivingEntity pickFromGroup() {
        if (switching.get() == Switching.OnDeath && target != null && group.contains(target)) return target;
        for (LivingEntity member : group) {
            if (member.hurtTime == 0) return member;
        }
        return group.isEmpty() ? null : group.getFirst();
    }

    /** Real camera movement. While multi-target cycles hits, the view stays on one member. */
    private void turnToView() {
        if (!multi.get() || switching.get() == Switching.OnDeath) view = target;
        else if (view == null || !group.contains(view)) view = group.isEmpty() ? null : group.getFirst();
        if (view == null) return;

        Vec3d to = view.getBoundingBox().getCenter().subtract(mc.player.getEyePos());
        float yaw = (float) Math.toDegrees(Math.atan2(to.z, to.x)) - 90;
        float pitch = (float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z)));
        mc.player.setYaw(mc.player.getYaw() + step(MathHelper.wrapDegrees(yaw - mc.player.getYaw())));
        mc.player.setPitch(MathHelper.clamp(mc.player.getPitch() + step(pitch - mc.player.getPitch()), -90, 90));
    }

    private float step(float error) {
        if (Math.abs(error) < 0.5f) return 0;
        return (float) MathHelper.clamp(error / smoothing.get(), -speed.get(), speed.get());
    }

    private void click() {
        if (!mc.isWindowFocused() || mc.player.isUsingItem() || mc.options.attackKey.isPressed()) {
            nextClick = 0;
            return;
        }
        long now = System.nanoTime();
        if (nextClick != 0 && now < nextClick) return;
        boolean byCooldown = timing.get() == Timing.WeaponCooldown;
        if (byCooldown && mc.player.getAttackCooldownProgress(0.5f) < 1) return;

        if (target != null && inReach(target)) {
            if (byCooldown && target.hurtTime > 0) return;
            mc.interactionManager.attackEntity(mc.player, target);
            mc.player.swingHand(Hand.MAIN_HAND);
            if (group.remove(target)) group.addLast(target);
        } else {
            Utils.leftClick();
        }

        int low = Math.min(minCps.get(), maxCps.get()), high = Math.max(minCps.get(), maxCps.get());
        double cps = byCooldown || !randomInterval.get() || high == low
            ? high : ThreadLocalRandom.current().nextDouble(low, high);
        long base = nextClick == 0 ? now : Math.max(nextClick, now - 50_000_000L);
        nextClick = base + (long) (1_000_000_000L / cps);
    }

    private boolean inReach(LivingEntity entity) {
        Box box = entity.getBoundingBox();
        Vec3d eye = mc.player.getEyePos();
        Vec3d nearest = new Vec3d(MathHelper.clamp(eye.x, box.minX, box.maxX),
            MathHelper.clamp(eye.y, box.minY, box.maxY), MathHelper.clamp(eye.z, box.minZ, box.maxZ));
        double reach = mc.player.getEntityInteractionRange();
        return eye.squaredDistanceTo(nearest) <= reach * reach;
    }

    @EventHandler
    private void onRender2D(Render2DEvent event) {
        double half = fov.get() / 2;
        if (!showFov.get() || half >= 90 || mc.currentScreen != null) return;

        double radius = RenderUtils.projection.m11() * event.screenHeight / 2.0 * Math.tan(Math.toRadians(half));
        double cx = event.screenWidth / 2.0, cy = event.screenHeight / 2.0;

        Renderer2D.COLOR.begin();
        for (int i = 0; i < 64; i++) {
            double a = Math.PI * i / 32, b = Math.PI * (i + 1) / 32;
            Renderer2D.COLOR.line(cx + Math.cos(a) * radius, cy + Math.sin(a) * radius,
                cx + Math.cos(b) * radius, cy + Math.sin(b) * radius, fovColor.get());
        }
        Renderer2D.COLOR.render();
    }

    @Override
    public String getInfoString() {
        return target == null ? null : EntityUtils.getName(target);
    }
}
