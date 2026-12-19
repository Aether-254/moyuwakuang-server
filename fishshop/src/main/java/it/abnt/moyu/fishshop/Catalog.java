package it.abnt.moyu.fishshop;

import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.potion.PotionType;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class Catalog {
    public record Entry(String key, Material material, long price, int limit, String oreKey, PotionType potion, Integer flight) {
        public Entry(String key, Material material, long price, int limit, String oreKey) {
            this(key,material,price,limit,oreKey,null,null);
        }
    }
    private final Path file;
    private Map<String, Map<String, Entry>> entries = Map.of();
    public Catalog(Path file) throws Exception { this.file = file; reload(); }
    public void reload() throws Exception {
        var yaml = new YamlConfiguration();
        yaml.load(file.toFile());
        entries = validate(yaml);
    }
    private static Map<String, Map<String, Entry>> validate(YamlConfiguration yaml) {
        var result = new LinkedHashMap<String, Map<String, Entry>>();
        for (String side : List.of("sell", "shop", "repair")) {
            var section = yaml.getConfigurationSection(side);
            if (section == null && side.equals("repair")) { result.put(side,Map.of());continue; }
            if (section == null) throw new IllegalArgumentException("缺少 " + side + " 配置");
            var map = new LinkedHashMap<String, Entry>();
            for (String key : section.getKeys(false)) {
                if (!key.matches("[a-z0-9_]{1,64}")) throw new IllegalArgumentException("无效商品 ID: " + key);
                String base = key + ".";
                Material material = Material.matchMaterial(section.getString(base + "material", ""));
                if (material == null || !material.isItem() || material.isAir()) throw new IllegalArgumentException("无效物品: " + key);
                long price = FishMoney.parse(section.getString(base + "price"));
                int limit = section.getInt(base + "limit", 0);
                String ore = section.getString(base + "ore-key", key);
                if (price <= 0 || limit < 0 || !ore.matches("[a-z0-9_]{1,64}")) throw new IllegalArgumentException("无效价格或限购: " + key);
                PotionType potion=null;
                if(section.contains(base+"potion")) {
                    try { potion=PotionType.valueOf(section.getString(base+"potion","").toUpperCase(Locale.ROOT)); }
                    catch(IllegalArgumentException error) { throw new IllegalArgumentException("无效药水类型: "+key); }
                    if(!side.equals("shop")||!Set.of(Material.POTION,Material.SPLASH_POTION,Material.LINGERING_POTION,Material.TIPPED_ARROW).contains(material))
                        throw new IllegalArgumentException("药水属性只适用于药水类购买商品: "+key);
                }
                Integer flight=null;
                if(section.contains(base+"flight")) {
                    if(!section.isInt(base+"flight"))throw new IllegalArgumentException("烟花飞行时长必须是整数: "+key);
                    flight=section.getInt(base+"flight");
                    if(!side.equals("shop")||material!=Material.FIREWORK_ROCKET||flight<1||flight>3)
                        throw new IllegalArgumentException("烟花飞行时长必须为 1..3: "+key);
                }
                if(side.equals("repair")&&(material.getMaxDurability()<=0||limit!=0))
                    throw new IllegalArgumentException("修理只支持耐久装备，且不能设置限购: "+key);
                map.put(key, new Entry(key, material, price, limit, ore,potion,flight));
            }
            result.put(side, Collections.unmodifiableMap(map));
        }
        return Collections.unmodifiableMap(result);
    }
    public Collection<Entry> list(String side) { return side(side).values(); }
    private Map<String, Entry> side(String side) {
        var map = entries.get(side);
        if (map == null) throw new IllegalArgumentException("类别必须是 sell、shop 或 repair");
        return map;
    }
    public Entry find(String side, String name) {
        var map = side(side);
        var exact = map.get(name.toLowerCase(Locale.ROOT));
        if (exact != null) return exact;
        Material material = Material.matchMaterial(name);
        var matches = map.values().stream().filter(e -> e.material() == material).toList();
        if (matches.size() > 1) throw new IllegalArgumentException("该物品有多个条目，请使用商品 ID");
        return matches.isEmpty() ? null : matches.getFirst();
    }
    public Entry modify(String side, String name, String amount) throws Exception {
        Entry old = find(side, name);
        Material material = old == null ? Material.matchMaterial(name) : old.material();
        if (material == null || !material.isItem() || material.isAir()) throw new IllegalArgumentException("新商品请使用有效 Minecraft 物品名");
        long price = FishMoney.parse(amount);
        if (price <= 0) throw new IllegalArgumentException("单价必须大于 0");
        String key = old == null ? material.name().toLowerCase(Locale.ROOT) : old.key();
        var yaml = new YamlConfiguration();
        yaml.load(file.toFile());
        yaml.set(side + "." + key + ".material", material.name());
        yaml.set(side + "." + key + ".price", FishMoney.format(price));
        var candidate = validate(yaml);
        Path temp = Files.createTempFile(file.getParent(), "prices-", ".tmp");
        try {
            yaml.save(temp.toFile());
            try { Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temp); }
        entries = candidate;
        return entries.get(side).get(key);
    }
}
