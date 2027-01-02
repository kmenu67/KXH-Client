package khangdz.kxhclient.module.combat;

import khangdz.kxhclient.module.Category;
import khangdz.kxhclient.module.Module;

/**
 * Keeps your own velocity unchanged by the server's knockback and explosion packets. Movement,
 * jumping, falling and water currents are computed by the game itself and are not affected.
 */
public final class AntiKnockback extends Module {
    public AntiKnockback() {
        super("anti_knockback", "Anti Knockback", "Ignores knockback from hits and explosions", Category.COMBAT);
    }
}
