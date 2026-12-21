package dtapring;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;

public class DtapRing implements ClientModInitializer {
    private double fall, lastY;
    private int ringTicks;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("dtapring", "ring"),
                (g, delta) -> { if (ringTicks > 0) drawRing(g); });
    }

    private void tick(Minecraft mc) {
        Player me = mc.player;
        if (me == null || mc.level == null) { ringTicks = 0; fall = 0; return; }

        double dy = me.getY() - lastY;
        lastY = me.getY();
        if (me.onGround() || me.isInWater() || me.onClimbable() || me.isFallFlying()
                || me.getAbilities().flying || dy > 0) fall = 0;
        else if (dy > -10) fall -= dy;

        if (canDtap(mc, me)) ringTicks = 10;
        else if (ringTicks > 0 && me.getMainHandItem().is(Items.MACE)) ringTicks--;
        else ringTicks = 0;
    }

    private boolean canDtap(Minecraft mc, Player me) {
        ItemStack spear = me.getMainHandItem();
        if (!spear.has(DataComponents.KINETIC_WEAPON) || fall <= 1.5) return false;

        ItemStack mace = null;
        for (int i = 0; i < 9; i++) {
            ItemStack s = me.getInventory().getItem(i);
            if (s.is(Items.MACE) && (mace == null
                    || level(s, Enchantments.DENSITY) > level(mace, Enchantments.DENSITY))) mace = s;
        }
        if (mace == null) return false;

        Player target = findTarget(mc, me);
        if (target == null || target.isBlocking()) return false;
        boolean main = target.getMainHandItem().is(Items.TOTEM_OF_UNDYING);
        boolean off = target.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
        if (main == off) return false; // нет тотема или их два

        float raw = (float) me.getAttributeValue(Attributes.ATTACK_DAMAGE);
        int sharp = level(spear, Enchantments.SHARPNESS);
        if (sharp > 0) raw += 0.5f * sharp + 0.5f;

        if (me.isUsingItem()) { // разгон
            Vec3 rel = velocity(me).subtract(velocity(target));
            double speed = rel.dot(me.getViewVector(1f)) * 20; // блоков в секунду
            if (speed < 4.6) return false;
            raw = (float) (me.getAttributeValue(Attributes.ATTACK_DAMAGE)
                    + Math.floor(speed * multiplier(spear.getItem())));
        } else if (me.getAttackStrengthScale(0f) < 1f) {
            return false;
        }

        if (reduce(target, raw) < target.getHealth() + target.getAbsorptionAmount()) return false;

        // Булава сразу после смены слота: слабый заряд, без крита
        double bonus = fall <= 3 ? 4 * fall : fall <= 8 ? 12 + 2 * (fall - 3) : 22 + (fall - 8);
        bonus += 0.5 * level(mace, Enchantments.DENSITY) * fall;
        float maceRaw = (float) (1.2 + bonus);

        // Из-за кадров неуязвимости проходит только разница. После тотема: 1 HP + 8 поглощения
        return maceRaw > raw && reduce(target, maceRaw - raw) >= 9f;
    }

    private static Player findTarget(Minecraft mc, Player me) {
        Vec3 from = me.getEyePosition();
        Vec3 to = from.add(me.getViewVector(1f).scale(4.5));
        Player best = null;
        double bestDist = Double.MAX_VALUE;
        for (Player p : mc.level.players()) {
            if (p == me || !p.isAlive() || p.isSpectator()) continue;
            Vec3 hit = p.getBoundingBox().clip(from, to).orElse(null);
            if (hit == null) continue;
            double d = from.distanceTo(hit);
            if (d < bestDist) { bestDist = d; best = p; }
        }
        // копьё не бьёт ближе 2 блоков, булава дотягивается примерно до 3
        return best != null && bestDist >= 2 && bestDist <= 3.2 && me.hasLineOfSight(best) ? best : null;
    }

    private static Vec3 velocity(Player p) {
        return new Vec3(p.getX() - p.xo, p.getY() - p.yo, p.getZ() - p.zo);
    }

    private static float reduce(Player t, float damage) {
        float armor = (float) t.getAttributeValue(Attributes.ARMOR);
        float tough = (float) t.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
        float def = Math.max(armor * 0.2f, Math.min(20f, armor - damage / (2f + tough / 4f)));
        damage *= 1f - def / 25f;
        int prot = 0;
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            prot += level(t.getItemBySlot(slot), Enchantments.PROTECTION);
        }
        return damage * (1f - Math.min(20, prot) / 25f);
    }

    private static int level(ItemStack stack, ResourceKey<Enchantment> key) {
        for (var e : stack.getEnchantments().entrySet()) {
            if (e.getKey().is(key)) return e.getIntValue();
        }
        return 0;
    }

    private static double multiplier(Item item) {
        if (item == Items.NETHERITE_SPEAR) return 1.2;
        if (item == Items.DIAMOND_SPEAR) return 1.075;
        if (item == Items.IRON_SPEAR) return 0.95;
        if (item == Items.STONE_SPEAR || item == Items.COPPER_SPEAR) return 0.82;
        return 0.7;
    }

    private static void drawRing(GuiGraphics g) {
        int cx = g.guiWidth() / 2, cy = g.guiHeight() / 2;
        for (int a = 0; a < 360; a += 4) {
            int x = cx + (int) Math.round(Math.cos(Math.toRadians(a)) * 10);
            int y = cy + (int) Math.round(Math.sin(Math.toRadians(a)) * 10);
            g.fill(x, y, x + 1, y + 1, 0xFFFF2020);
        }
    }
}
