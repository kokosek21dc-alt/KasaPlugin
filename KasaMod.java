package pl.kasa;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Identifier;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public class KasaMod implements ClientModInitializer {

    // ======================= USTAWIENIA (mozesz zmieniac) =======================

    // Cena za 1 sztuke
    private static final Map<Item, Double> PRICES = new LinkedHashMap<>();
    static {
        PRICES.put(Items.REDSTONE, 0.89);
        PRICES.put(Items.DIAMOND, 8.17);
        PRICES.put(Items.LAPIS_LAZULI, 0.97);
        PRICES.put(Items.RAW_IRON, 1.0);
        PRICES.put(Items.IRON_INGOT, 1.0);
    }

    // Pozycja napisu wzgledem srodka ekranu (w pikselach).
    // OFFSET_X dodatni = w prawo, ujemny = w lewo. OFFSET_Y dodatni = nizej.
    private static final int OFFSET_X = 30;
    private static final int OFFSET_Y = 12;

    // Kolor napisu (zielony), format 0xAARRGGBB
    private static final int COLOR = 0xFF55FF55;

    // Jak dlugo (ms) napis jest widoczny; kolejne przedmioty w tym czasie sie sumuja
    private static final long SHOW_MS = 3000;

    // ============================================================================

    private final Map<Item, Integer> lastCounts = new HashMap<>();
    private int warmup = 40;          // po wejsciu na swiat czekamy chwile, zeby nie liczyc ladowania eq
    private double shownGain = 0.0;
    private long lastGainTime = 0L;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::onTick);

        HudElementRegistry.attachElementBefore(
                VanillaHudElements.CHAT,
                Identifier.of("kasamod", "gain"),
                (context, tickCounter) -> render(context)
        );
    }

    private void onTick(MinecraftClient client) {
        if (client.player == null) {
            lastCounts.clear();
            warmup = 40;
            shownGain = 0.0;
            return;
        }

        PlayerInventory inv = client.player.getInventory();
        Map<Item, Integer> now = countItems(inv);

        if (warmup > 0) {
            warmup--;
            lastCounts.clear();
            lastCounts.putAll(now);
            return;
        }

        double gain = 0.0;
        for (Map.Entry<Item, Double> e : PRICES.entrySet()) {
            Item item = e.getKey();
            int before = lastCounts.getOrDefault(item, 0);
            int after = now.getOrDefault(item, 0);
            if (after > before) {
                gain += (after - before) * e.getValue();
            }
        }

        lastCounts.clear();
        lastCounts.putAll(now);

        if (gain > 0) {
            long t = System.currentTimeMillis();
            if (t - lastGainTime > SHOW_MS) {
                shownGain = 0.0;
            }
            shownGain += gain;
            lastGainTime = t;
        }
    }

    private Map<Item, Integer> countItems(PlayerInventory inv) {
        Map<Item, Integer> counts = new HashMap<>();
        for (int i = 0; i < inv.size(); i++) {
            ItemStack stack = inv.getStack(i);
            if (stack.isEmpty()) continue;
            Item item = stack.getItem();
            if (PRICES.containsKey(item)) {
                counts.merge(item, stack.getCount(), Integer::sum);
            }
        }
        return counts;
    }

    private void render(DrawContext context) {
        if (shownGain <= 0) return;
        if (System.currentTimeMillis() - lastGainTime > SHOW_MS) return;

        MinecraftClient client = MinecraftClient.getInstance();
        int width = client.getWindow().getScaledWidth();
        int height = client.getWindow().getScaledHeight();

        String text = "+" + String.format(Locale.US, "%.2f", shownGain) + "$";
        int textWidth = client.textRenderer.getWidth(text);

        int x = width / 2 + OFFSET_X - textWidth / 2;
        int y = height / 2 + OFFSET_Y;

        context.drawTextWithShadow(client.textRenderer, text, x, y, COLOR);
    }
}
