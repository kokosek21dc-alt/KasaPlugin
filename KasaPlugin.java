package pl.kasa;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class KasaPlugin extends JavaPlugin implements Listener {

    private final Map<UUID, Double> balances = new HashMap<>();
    private final Map<Material, Double> prices = new EnumMap<>(Material.class);

    // Przedmioty wyrzucone przez graczy - ich ponowne podniesienie nie daje kasy
    private final Set<UUID> droppedItems = new HashSet<>();

    // Zarobek zsumowany w krotkim oknie czasu (zeby nie migalo przy kazdym przedmiocie)
    private final Map<UUID, Double> recentGain = new HashMap<>();
    private final Map<UUID, Long> lastPickup = new HashMap<>();

    private File dataFile;
    private String currency = "$";
    private int offsetSpaces = 12;
    private long combineMillis = 3000;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadSettings();
        loadData();

        getServer().getPluginManager().registerEvents(this, this);

        long period = Math.max(10, getConfig().getLong("autosave-seconds", 300)) * 20L;
        getServer().getScheduler().runTaskTimerAsynchronously(this, this::saveData, period, period);
    }

    @Override
    public void onDisable() {
        saveData();
    }

    // ---------------------------------------------------------------- config

    private void loadSettings() {
        reloadConfig();
        currency = getConfig().getString("currency-symbol", "$");
        offsetSpaces = getConfig().getInt("offset-spaces", 12);
        combineMillis = Math.max(1, getConfig().getLong("show-seconds", 3)) * 1000L;
        prices.clear();

        ConfigurationSection section = getConfig().getConfigurationSection("prices");
        if (section == null) return;

        for (String key : section.getKeys(false)) {
            Material mat = Material.matchMaterial(key);
            if (mat == null) {
                getLogger().warning("Nieznany material w configu: " + key);
                continue;
            }
            prices.put(mat, section.getDouble(key));
        }
    }

    // ------------------------------------------------------------------ data

    private void loadData() {
        dataFile = new File(getDataFolder(), "data.yml");
        if (!dataFile.exists()) return;

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection section = yaml.getConfigurationSection("balances");
        if (section == null) return;

        for (String key : section.getKeys(false)) {
            try {
                balances.put(UUID.fromString(key), section.getDouble(key));
            } catch (IllegalArgumentException ignored) {
                // zly UUID w pliku - pomijamy
            }
        }
    }

    private synchronized void saveData() {
        YamlConfiguration yaml = new YamlConfiguration();
        Map<UUID, Double> copy;
        synchronized (balances) {
            copy = new HashMap<>(balances);
        }
        for (Map.Entry<UUID, Double> e : copy.entrySet()) {
            yaml.set("balances." + e.getKey(), e.getValue());
        }
        try {
            getDataFolder().mkdirs();
            yaml.save(dataFile);
        } catch (IOException ex) {
            getLogger().severe("Nie udalo sie zapisac data.yml: " + ex.getMessage());
        }
    }

    // ---------------------------------------------------------------- events

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        droppedItems.add(e.getItemDrop().getUniqueId());
    }

    @EventHandler
    public void onDespawn(ItemDespawnEvent e) {
        droppedItems.remove(e.getEntity().getUniqueId());
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (!(e.getEntity() instanceof Player player)) return;

        Item item = e.getItem();
        if (droppedItems.remove(item.getUniqueId())) return; // wyrzucone przez gracza

        ItemStack stack = item.getItemStack();
        Double price = prices.get(stack.getType());
        if (price == null) return;

        // getRemaining() = ile zostalo na ziemi, jesli eq bylo prawie pelne
        int picked = stack.getAmount() - e.getRemaining();
        if (picked <= 0) return;

        double gain = picked * price;
        UUID id = player.getUniqueId();

        synchronized (balances) {
            balances.merge(id, gain, Double::sum);
        }

        // sumujemy zarobek, jesli kolejne przedmioty padaja w krotkim odstepie
        long now = System.currentTimeMillis();
        long last = lastPickup.getOrDefault(id, 0L);
        double total = (now - last > combineMillis) ? gain : recentGain.getOrDefault(id, 0.0) + gain;
        recentGain.put(id, total);
        lastPickup.put(id, now);

        showGain(player, total);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        recentGain.remove(id);
        lastPickup.remove(id);
        // zapis przy wyjsciu gracza, zeby nic nie przepadlo przy crashu
        getServer().getScheduler().runTaskAsynchronously(this, this::saveData);
    }

    // --------------------------------------------------------------- display

    private void showGain(Player player, double total) {
        Component text = Component.text(pad("+" + format(total)), NamedTextColor.GREEN);
        Title.Times times = Title.Times.times(
                Duration.ZERO,
                Duration.ofMillis(combineMillis),
                Duration.ofMillis(500)
        );
        // pusty tytul + podtytul = napis tuz pod srodkiem ekranu
        player.showTitle(Title.title(Component.empty(), text, times));
    }

    /** Spacje przesuwaja wysrodkowany napis w prawo (wartosc dodatnia) lub w lewo (ujemna). */
    private String pad(String text) {
        String spaces = " ".repeat(Math.abs(offsetSpaces));
        return offsetSpaces >= 0 ? spaces + text : text + spaces;
    }

    // -------------------------------------------------------------- commands

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "saldo" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage("Ta komenda jest tylko dla graczy.");
                    return true;
                }
                double bal;
                synchronized (balances) {
                    bal = balances.getOrDefault(player.getUniqueId(), 0.0);
                }
                player.sendMessage(Component.text("Twoje saldo: ", NamedTextColor.GRAY)
                        .append(Component.text(format(bal), NamedTextColor.GREEN)));
                return true;
            }
            case "kasareload" -> {
                loadSettings();
                sender.sendMessage(Component.text("Config przeladowany.", NamedTextColor.GREEN));
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    private String format(double amount) {
        return String.format(Locale.US, "%.2f%s", amount, currency);
    }
}
