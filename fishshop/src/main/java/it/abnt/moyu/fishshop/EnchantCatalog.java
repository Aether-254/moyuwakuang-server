package it.abnt.moyu.fishshop;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import java.nio.file.Path;
import java.util.*;

public final class EnchantCatalog {
    public record Cost(long fish, double chance, Map<Material, Integer> materials) {}
    public record Offer(String id, String label, Enchantment enchantment, int maximum) {}
    public record Settings(int downgradeFrom, int breakAfter, boolean consecutive, int repairSuccesses,
                           Cost repair, Map<Integer, Cost> levels, Map<String, Offer> offers) {}
    private final Path file;
    private Settings settings;
    public EnchantCatalog(Path file) throws Exception { this.file = file; reload(); }
    public Settings settings() { return settings; }
    public void reload() throws Exception {
        var yaml = new YamlConfiguration();
        yaml.load(file.toFile());
        int downgrade = integer(yaml, "downgrade-from", 1, 255);
        int breakAfter = integer(yaml, "break-after-failures", 1, 1000);
        String counting = yaml.getString("failure-counting", "cumulative");
        if (!Set.of("cumulative", "consecutive").contains(counting)) throw invalid("failure-counting");
        int repairs = integer(yaml, "repair.successes-required", 1, 1000);
        Cost repair = cost(section(yaml, "repair"));
        var levels = new LinkedHashMap<Integer, Cost>();
        var levelSection = section(yaml, "levels");
        for (String key : levelSection.getKeys(false)) {
            if (!key.matches("[1-9][0-9]{0,2}") || Integer.parseInt(key) > 255) throw invalid("levels." + key);
            levels.put(Integer.parseInt(key), cost(section(levelSection, key)));
        }
        var offers = new LinkedHashMap<String, Offer>();
        var offerSection = section(yaml, "enchantments");
        for (String id : offerSection.getKeys(false)) {
            if (!id.matches("[a-z0-9_]{1,48}")) throw invalid(id);
            var enchantment = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(id));
            if (enchantment == null) throw invalid(id);
            var entry = section(offerSection, id);
            int maximum = integer(entry, "max-level", 1, enchantment.getMaxLevel());
            for (int level = 1; level <= maximum; level++) if (!levels.containsKey(level)) throw invalid("missing level " + level);
            offers.put(id, new Offer(id, entry.getString("label", id), enchantment, maximum));
        }
        if (offers.isEmpty()) throw invalid("enchantments empty");
        settings = new Settings(downgrade, breakAfter, counting.equals("consecutive"), repairs, repair,
                Collections.unmodifiableMap(levels), Collections.unmodifiableMap(offers));
    }
    private static Cost cost(ConfigurationSection section) {
        long fish = FishMoney.parse(section.getString("fish"));
        Object rawChance = section.get("chance");
        if (fish <= 0 || !(rawChance instanceof Number number)) throw invalid(section.getCurrentPath());
        double chance = number.doubleValue();
        if (!Double.isFinite(chance) || chance < 0 || chance > 1) throw invalid("chance");
        var materials = new LinkedHashMap<Material, Integer>();
        var costs = section(section, "materials");
        for (String name : costs.getKeys(false)) {
            var material = Material.matchMaterial(name);
            if (material == null || material.isAir() || !material.isItem() || material.getMaxDurability() > 0 || materials.containsKey(material))
                throw invalid("materials." + name);
            materials.put(material, integer(costs, name, 1, 2304));
        }
        if (materials.isEmpty()) throw invalid("materials empty");
        return new Cost(fish, chance, Collections.unmodifiableMap(materials));
    }
    private static ConfigurationSection section(ConfigurationSection parent, String key) {
        var section = parent.getConfigurationSection(key);
        if (section == null) throw invalid(parent.getCurrentPath() + "." + key);
        return section;
    }
    private static int integer(ConfigurationSection section, String key, int min, int max) {
        if (!section.isInt(key)) throw invalid(key);
        int value = section.getInt(key);
        if (value < min || value > max) throw invalid(key);
        return value;
    }
    private static IllegalArgumentException invalid(String key) {
        return new IllegalArgumentException("enchants.yml 配置无效: " + key);
    }
}
