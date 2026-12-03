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

import java.util.ArrayDeque;
import java.util.Deque;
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
        PRICES.put(Items.DIAMOND, 8.37);
        PRICES.put(Items.LAPIS_LAZULI, 0.94);
        PRICES.put(Items.RAW_IRON, 1.47);
        PRICES.put(Items.IRON_INGOT, 1.47);
    }

    // Pozycja napisu wzgledem srodka ekranu (w pikselach).
    // OFFSET_X dodatni = w prawo, ujemny = w lewo. OFFSET_Y dodatni = nizej.
    private static final int OFFSET_X = 30;
    private static final int OFFSET_Y = 12;

    // Odstep (w pikselach) miedzy napisem "+X$" a licznikiem pod nim
    private static final int SUMMARY_GAP = 12;

    // Kolory (format 0xAARRGGBB)
    private static final int COLOR_GAIN = 0xFF55FF55;     // jasny zielony: "+0.89$"
    private static final int COLOR_SUMMARY = 0xFF00CC00;  // ciemniejszy zielony: licznik z 5 minut

    // Jak dlugo (ms) widoczny jest napis "+X$"; kolejne przedmioty w tym czasie sie sumuja
    private static final long SHOW_MS = 3000;

    // Okno licznika: ile ms wstecz liczymy zarobek (5 minut)
    private static final long WINDOW_MS = 5L * 60L * 1000L;

    // ============================================================================

    private final Map<Item, Integer> lastCounts = new HashMap<>();
    private int warmup = 40;          // po wejsciu na swiat czekamy chwile, zeby nie liczyc ladowania eq
    private double shownGain = 0.0;
    private long lastGainTime = 0L;

    // Historia zarobkow: {czas_ms, kwota}
    private final Deque<double[]> history = new ArrayDeque<>();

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
            history.clear();
            warmup = 40;
            shownGain = 0.0;
            return;
        }

        long t = System.currentTimeMillis();

        // usuwamy wpisy starsze niz 5 minut
        while (!history.isEmpty() && t - (long) history.peekFirst()[0] > WINDOW_MS) {
            history.pollFirst();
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
            if (t - lastGainTime > SHOW_MS) {
                shownGain = 0.0;
            }
            shownGain += gain;
            lastGainTime = t;
            history.addLast(new double[]{t, gain});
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
        long t = System.currentTimeMillis();

        MinecraftClient client = MinecraftClient.getInstance();
        int width = client.getWindow().getScaledWidth();
        int height = client.getWindow().getScaledHeight();
        int centerX = width / 2 + OFFSET_X;
        int y = height / 2 + OFFSET_Y;

        // 1) "+X$" - chwilowy napis po podniesieniu przedmiotu
        if (shownGain > 0 && t - lastGainTime <= SHOW_MS) {
            String text = "+" + String.format(Locale.US, "%.2f", shownGain) + "$";
            int w = client.textRenderer.getWidth(text);
            context.drawTextWithShadow(client.textRenderer, text, centerX - w / 2, y, COLOR_GAIN);
        }

        // 2) licznik pod spodem: suma z ostatnich 5 minut (znika, gdy nic nie zarobiles przez 5 minut)
        double sum = 0.0;
        for (double[] entry : history) {
            if (t - (long) entry[0] <= WINDOW_MS) {
                sum += entry[1];
            }
        }
        if (sum > 0) {
            String text = "Ostatnie 5 min: " + String.format(Locale.US, "%.2f", sum) + "$";
            int w = client.textRenderer.getWidth(text);
            context.drawTextWithShadow(client.textRenderer, text, centerX - w / 2, y + SUMMARY_GAP, COLOR_SUMMARY);
        }
    }
}
