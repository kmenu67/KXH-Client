package khangdz.kxhclient.module.combat;

import khangdz.kxhclient.util.Lang;
import khangdz.kxhclient.mixin.ClientWorldAccessor;
import khangdz.kxhclient.mixin.PendingUpdateManagerAccessor;
import khangdz.kxhclient.module.Category;
import khangdz.kxhclient.module.Module;
import khangdz.kxhclient.setting.BoolSetting;
import khangdz.kxhclient.setting.NumberSetting;
import khangdz.kxhclient.util.Targets;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.EndCrystalEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.Map;

public final class AutoCrystal extends Module {
    private static final int RETRY_TICKS = 5;
    private static final int BLOCKED_TICKS = 10;
    private static final int REFUSED_TICKS = 20;

    private final NumberSetting targetRange = add(new NumberSetting("range", "Target range", 6, 2, 12, 0.5));
    private final NumberSetting minHealth = add(new NumberSetting("min_health", "Stop below health", 8, 0, 20, 1));
    private final NumberSetting delay = add(new NumberSetting("delay", "Delay (ticks)", 0, 0, 10, 1));
    private final BoolSetting swapBack = add(new BoolSetting("swap_back", "Swap back", true));

    private final BoolSetting ownBase = add(new BoolSetting("own_base", "Always place own Obsidian", true));
    private final BoolSetting debug = add(new BoolSetting("debug", "Debug messages", false));

    /** WAIT_BASE: Obsidian sent, not yet answered. WAIT_CRYSTAL: crystal sent, not yet spawned. */
    private enum Phase { IDLE, WAIT_BASE, WAIT_CRYSTAL }

    private final Map<Integer, Long> attacked = new HashMap<>();
    /** Positions that just failed, kept only briefly and dropped when the target changes. */
    private final Map<BlockPos, Long> blocked = new HashMap<>();
    /** Obsidian the server confirmed as ours, for the current target only. */
    private final Set<BlockPos> own = new HashSet<>();
    private Phase phase = Phase.IDLE;
    private BlockPos pending;
    private long pendingDeadline;
    private int sequence;
    private int acknowledged = -1;
    private long answeredAt = -1;
    /** How often each position failed for this target, to back off only the bad ones. */
    private final Map<BlockPos, Integer> failures = new HashMap<>();
    private long ticks;
    private int cooldown;
    private PlayerEntity current;
    private int targetId = -1;
    private String status = "";

    public AutoCrystal() {
        super("auto_crystal", "Auto Crystal", "Uses Obsidian and End Crystal from your hotbar", Category.COMBAT);
    }

    @Override protected void onEnable() { onWorldChange(); }
    @Override protected void onDisable() { onWorldChange(); }

    @Override
    public void onWorldChange() {
        attacked.clear();
        reset();
        acknowledged = -1; // sequence numbers start again in a new world
        current = null;
        targetId = -1;
        cooldown = 0;
    }

    private void reset() {
        blocked.clear();
        failures.clear();
        own.clear();
        pending = null;
        phase = Phase.IDLE;
    }

    /** The server has processed every action up to this number and its block states are applied. */
    public void onActionAcknowledged(int value) {
        acknowledged = Math.max(acknowledged, value);
        if (pending == null || acknowledged < sequence) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (phase == Phase.WAIT_BASE && current != null && !current.isRemoved() && canAct(client)) {
            confirmBase(client, current); // place the crystal now, not next tick
        } else if (phase == Phase.WAIT_CRYSTAL && answeredAt < 0) {
            answeredAt = ticks;
        }
    }

    private boolean canAct(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        return isEnabled() && player != null && client.currentScreen == null && player.isAlive()
                && !player.isSpectator() && !player.isUsingItem()
                && player.getHealth() + player.getAbsorptionAmount() >= minHealth.get();
    }

    public void onEntitySpawn(Entity entity) {
        if (!isEnabled() || !(entity instanceof EndCrystalEntity)) return;
        if (pending != null && entity.getBlockPos().equals(pending.up())) finish();
        // Detonate as soon as it exists.
        MinecraftClient client = MinecraftClient.getInstance();
        if (cooldown == 0 && current != null && !current.isRemoved() && canAct(client)
                && isHittable(client.player, current, entity)) {
            attackCrystal(client, entity);
        }
    }

    private boolean isHittable(ClientPlayerEntity player, PlayerEntity target, Entity crystal) {
        double reach = player.getEntityInteractionRange();
        return crystal.squaredDistanceTo(target) <= 36
                && distanceSquared(player.getEyePos(), crystal.getBoundingBox()) <= reach * reach;
    }

    private void attackCrystal(MinecraftClient client, Entity crystal) {
        if (attacked.containsKey(crystal.getId())) return;
        client.interactionManager.attackEntity(client.player, crystal);
        client.player.swingHand(Hand.MAIN_HAND);
        attacked.put(crystal.getId(), ticks);
        if (pending != null && crystal.getBlockPos().equals(pending.up())) finish();
        cooldown = delay.intValue();
    }

    private void finish() {
        pending = null;
        phase = Phase.IDLE;
    }

    private void fail(MinecraftClient client, String reason, int blockTicks) {
        // 10 ticks the first time, doubling for a position that keeps failing.
        int count = failures.merge(pending, 1, Integer::sum);
        blocked.put(pending, ticks + Math.min(blockTicks << Math.min(count - 1, 3), 100));
        report(client, reason, pending);
        finish();
    }

    private void report(MinecraftClient client, String reason, BlockPos pos) {
        if (!debug.get() || reason.equals(status)) return;
        status = reason;
        String detail = (current == null ? "" : " | " + current.getName().getString()
                + " " + current.getBlockPos().toShortString())
                + (pos == null ? "" : " | " + pos.toShortString() + " "
                + client.world.getBlockState(pos).getBlock().getName().getString())
                + " | slot " + (client.player.getInventory().getSelectedSlot() + 1);
        client.inGameHud.setOverlayMessage(Text.literal(Lang.t(reason) + detail), false);
    }

    @Override
    public void tick(MinecraftClient client) {
        ticks++;
        ClientPlayerEntity player = client.player;
        // Timeouts are handled before any early return.
        boolean missing = phase == Phase.WAIT_CRYSTAL && answeredAt >= 0 && ticks - answeredAt >= 3;
        if (pending != null && (ticks >= pendingDeadline || missing)) {
            fail(client, phase == Phase.WAIT_BASE ? "No answer from server" : "Crystal did not appear", BLOCKED_TICKS);
        }
        if (client.currentScreen != null || !player.isAlive() || player.isSpectator() || player.isUsingItem()) return;
        if (!player.canModifyBlocks()) return; // adventure mode
        if (findHotbar(player.getInventory(), Items.END_CRYSTAL) < 0) {
            if (ticks % 40 == 1) {
                client.inGameHud.setOverlayMessage(Text.literal(Lang.t("Auto Crystal: no End Crystal in hotbar")), false);
            }
            return;
        }
        if (player.getHealth() + player.getAbsorptionAmount() < minHealth.get()) return;
        current = findTarget(client);
        if (current == null) return;
        if (current.getId() != targetId) { // nothing from the last opponent carries over
            targetId = current.getId();
            reset();
            report(client, "New target", null);
        }
        if (phase == Phase.WAIT_BASE && acknowledged >= sequence) {
            confirmBase(client, current);
            return;
        }
        if (cooldown > 0) {
            cooldown--;
            return;
        }
        if (!detonate(client, current) && phase == Phase.IDLE) place(client, current);
    }

    /** The server answered, so the world now shows whether the Obsidian really exists. */
    private void confirmBase(MinecraftClient client, PlayerEntity target) {
        BlockPos base = pending;
        if (!client.world.getBlockState(base).isOf(Blocks.OBSIDIAN)) {
            fail(client, "Server refused the Obsidian", REFUSED_TICKS);
        } else if (!canHoldCrystal(client, target, base)) {
            fail(client, "Position no longer valid", BLOCKED_TICKS);
        } else {
            own.add(base);
            report(client, "Obsidian confirmed", base);
            int crystalSlot = findHotbar(client.player.getInventory(), Items.END_CRYSTAL);
            int previous = client.player.getInventory().getSelectedSlot();
            client.player.getInventory().setSelectedSlot(crystalSlot);
            placeCrystal(client, base);
            if (swapBack.get()) client.player.getInventory().setSelectedSlot(previous);
        }
    }

    private void placeCrystal(MinecraftClient client, BlockPos base) {
        click(client, base, Direction.UP);
        pending = base;
        phase = Phase.WAIT_CRYSTAL;
        sequence = sentSequence(client);
        answeredAt = -1;
        pendingDeadline = ticks + confirmTicks(client);
    }

    /** Number the game gave to the interaction just sent. */
    private static int sentSequence(MinecraftClient client) {
        return ((PendingUpdateManagerAccessor) ((ClientWorldAccessor) client.world).kxhclient$pendingUpdates())
                .kxhclient$sequence();
    }

    private boolean canHoldCrystal(MinecraftClient client, PlayerEntity target, BlockPos base) {
        BlockPos above = base.up();
        Vec3d eye = client.player.getEyePos();
        double reach = client.player.getBlockInteractionRange();
        double attackReach = client.player.getEntityInteractionRange();
        return client.world.getBlockState(above).isAir() // cheapest and most often false
                && eye.squaredDistanceTo(Vec3d.ofCenter(base)) <= reach * reach
                // A crystal that cannot be attacked from here would just stay and block the spot.
                && distanceSquared(eye, new Box(above.getX() - 0.5, above.getY(), above.getZ() - 0.5,
                        above.getX() + 1.5, above.getY() + 2, above.getZ() + 1.5)) <= attackReach * attackReach
                && target.squaredDistanceTo(above.getX() + 0.5, above.getY(), above.getZ() + 0.5) <= 12
                && client.world.getOtherEntities(null, new Box(above.getX(), above.getY(), above.getZ(),
                        above.getX() + 1, above.getY() + 2, above.getZ() + 1)).isEmpty();
    }

    private PlayerEntity findTarget(MinecraftClient client) {
        double distance = targetRange.get() * targetRange.get();
        // Stay on the current target while it remains valid.
        if (current != null && !current.isRemoved() && current.getHealth() > 0
                && client.player.squaredDistanceTo(current) <= distance
                && Targets.canAttack(client.player, current)) return current;
        PlayerEntity best = null;
        for (PlayerEntity other : client.world.getPlayers()) {
            double d = client.player.squaredDistanceTo(other);
            if (d <= distance && other.getHealth() > 0 && Targets.canAttack(client.player, other)) {
                best = other;
                distance = d;
            }
        }
        return best;
    }

    /** Returns true if a usable crystal exists, whether it was hit now or is waiting for the server. */
    private boolean detonate(MinecraftClient client, PlayerEntity target) {
        attacked.values().removeIf(time -> ticks - time >= RETRY_TICKS);
        for (Entity entity : client.world.getEntities()) {
            if (!(entity instanceof EndCrystalEntity) || !entity.isAlive()) continue;
            if (!isHittable(client.player, target, entity)) continue;
            attackCrystal(client, entity);
            return true;
        }
        return false;
    }

    private void place(MinecraftClient client, PlayerEntity target) {
        blocked.values().removeIf(until -> ticks >= until);
        ClientPlayerEntity player = client.player;
        Vec3d eye = player.getEyePos();
        double reach = player.getBlockInteractionRange();
        double attackReach = player.getEntityInteractionRange();
        BlockPos feet = BlockPos.ofFloored(target.getX(), target.getY(), target.getZ());

        boolean hasObsidian = findHotbar(player.getInventory(), Items.OBSIDIAN) >= 0;
        BlockPos best = null;
        Direction bestSupport = null;
        double bestScore = Double.MAX_VALUE;
        for (int dy = -1; dy <= 0; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    BlockPos base = feet.add(dx, dy, dz);
                    if (blocked.containsKey(base) || client.world.isOutOfHeightLimit(base.up())
                            || !client.world.getWorldBorder().contains(base)) continue;
                    double score = target.squaredDistanceTo(base.getX() + 0.5, base.getY() + 1, base.getZ() + 0.5);
                    if (score >= bestScore || !canHoldCrystal(client, target, base)) continue;
                    BlockState state = client.world.getBlockState(base);
                    Direction support = null;
                    boolean solid = state.isOf(Blocks.OBSIDIAN) || state.isOf(Blocks.BEDROCK);
                    if (solid && ownBase.get() && !own.contains(base)) continue; // not placed by us
                    if (!solid) {
                        if (!hasObsidian) continue;
                        score += 1; // prefer a base that already exists
                        if (score >= bestScore || !state.isReplaceable()) continue;
                        // A moving player is ahead of where it is drawn here, so keep a margin around the block.
                        if (!client.world.getOtherEntities(null, new Box(base).expand(0.25, 0, 0.25),
                                e -> e instanceof LivingEntity || e instanceof EndCrystalEntity).isEmpty()) continue;
                        support = findSupport(client, base);
                        if (support == null) continue;
                    }
                    best = base;
                    bestSupport = support;
                    bestScore = score;
                }
            }
        }
        if (best == null) {
            report(client, hasObsidian ? "No valid position in reach" : "No Obsidian in hotbar", null);
            return;
        }

        PlayerInventory inventory = player.getInventory();
        int crystalSlot = findHotbar(inventory, Items.END_CRYSTAL);
        if (crystalSlot < 0) return;
        int previous = inventory.getSelectedSlot();
        if (bestSupport == null) { // the server already sent us this block
            inventory.setSelectedSlot(crystalSlot);
            placeCrystal(client, best);
        } else {
            inventory.setSelectedSlot(findHotbar(inventory, Items.OBSIDIAN));
            boolean accepted = click(client, best.offset(bestSupport), bestSupport.getOpposite());
            pending = best;
            if (accepted) {
                // What the client shows now is only its own guess. Wait for the server.
                sequence = sentSequence(client);
                phase = Phase.WAIT_BASE;
                pendingDeadline = ticks + confirmTicks(client) + 10;
                report(client, "Waiting for server", best);
            } else {
                fail(client, "Placement not accepted", BLOCKED_TICKS);
            }
        }
        if (swapBack.get()) inventory.setSelectedSlot(previous);
    }

    private static int findHotbar(PlayerInventory inventory, Item item) {
        for (int slot = 0; slot < 9; slot++) {
            if (inventory.getStack(slot).isOf(item)) return slot;
        }
        return -1;
    }

    private static double distanceSquared(Vec3d from, Box box) {
        double x = from.x - Math.clamp(from.x, box.minX, box.maxX);
        double y = from.y - Math.clamp(from.y, box.minY, box.maxY);
        double z = from.z - Math.clamp(from.z, box.minZ, box.maxZ);
        return x * x + y * y + z * z;
    }

    /** Time allowed for the server to answer, based on the current ping. */
    private static int confirmTicks(MinecraftClient client) {
        var entry = client.getNetworkHandler().getPlayerListEntry(client.player.getUuid());
        return 8 + (entry == null ? 0 : Math.min(entry.getLatency(), 2000) / 50);
    }

    /** A neighbour that can be clicked without opening a menu. */
    private static Direction findSupport(MinecraftClient client, BlockPos pos) {
        for (Direction direction : Direction.values()) {
            BlockPos next = pos.offset(direction);
            BlockState state = client.world.getBlockState(next);
            if (!state.isReplaceable() && !state.hasBlockEntity()
                    && state.createScreenHandlerFactory(client.world, next) == null) return direction;
        }
        return null;
    }

    private static boolean click(MinecraftClient client, BlockPos pos, Direction side) {
        Vec3d hit = Vec3d.ofCenter(pos).add(side.getOffsetX() * 0.5, side.getOffsetY() * 0.5, side.getOffsetZ() * 0.5);
        boolean accepted = client.interactionManager.interactBlock(client.player, Hand.MAIN_HAND,
                new BlockHitResult(hit, side, pos, false)).isAccepted();
        client.player.swingHand(Hand.MAIN_HAND);
        return accepted;
    }
}
