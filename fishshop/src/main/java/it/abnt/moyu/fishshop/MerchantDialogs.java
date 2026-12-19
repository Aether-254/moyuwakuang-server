package it.abnt.moyu.fishshop;

import com.fancyinnovations.fancydialogs.api.FancyDialogs;
import com.fancyinnovations.fancydialogs.api.data.DialogData;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import java.nio.file.*;
import java.util.*;

/** Owns only dialogs listed in merchants.yml, with prices read from the active catalog. */
public final class MerchantDialogs {
    private final FishShop shop;
    private final Gson json=new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    public MerchantDialogs(FishShop shop){this.shop=shop;}

    public void refresh() throws Exception {
        var yaml=new YamlConfiguration();yaml.load(shop.getDataFolder().toPath().resolve("merchants.yml").toFile());
        var merchants=yaml.getConfigurationSection("merchants");
        if(merchants==null)throw new IllegalArgumentException("缺少 merchants 配置");
        var pending=new LinkedHashMap<String,Map<String,Object>>();
        var labels=new HashMap<String,String>();
        for(String id:merchants.getKeys(false)) {
            if(!id.matches("[a-z0-9_]{1,64}"))throw new IllegalArgumentException("无效商店 ID: "+id);
            var merchant=merchants.getConfigurationSection(id);
            var buttons=new ArrayList<Map<String,Object>>();
            for(var offer:merchant.getMapList("items")) {
                String key=Objects.toString(offer.get("item"),"");
                String label=Objects.toString(offer.get("label"),key);
                Object quantity=offer.get("amount");
                if(!(quantity instanceof Integer amount)||amount<1||amount>2304)throw new IllegalArgumentException("无效按钮数量: "+id+"/"+key);
                var entry=shop.catalog().find("shop",key);
                if(entry==null)throw new IllegalArgumentException("商店引用未配置商品: "+id+"/"+key);
                labels.put(entry.material().name(),label);
                String total=FishMoney.format(Math.multiplyExact(entry.price(),amount));
                var button=button(label+" ×"+amount+" · "+total+" 🐟","console_command","fishshop shop {player} "+entry.key()+" "+amount);
                button.put("tooltip","单价 "+FishMoney.format(entry.price())+" 🐟"+(entry.limit()>0?"；每局限购 "+entry.limit()+" 个":""));
                buttons.add(button);
            }
            if(merchant.getBoolean("repair",false))buttons.add(button("装备修理与价目","open_dialog",id+"_repair"));
            if(merchant.getBoolean("enchanting",false))buttons.add(button("主手装备附魔 / 破损打造","moyu_forge","menu"));
            if(merchant.getBoolean("selling",false))for(var entry:shop.catalog().list("sell")) {
                String label="<lang:"+entry.material().translationKey()+"> · "+FishMoney.format(entry.price())+" 🐟/个";
                var sellButton=button(label,"console_command","fishshop sellall {player} "+entry.key());
                sellButton.put("tooltip","出售背包与副手中此类矿物，每次最多 "+shop.maxAmount()+" 个");buttons.add(sellButton);
            }
            buttons.add(button("查看余额","player_command","fishshop balance"));
            String body=merchant.getString("description","")+"\n"+(shop.testMode()?"本服使用测试鱼币，不能转出。":"使用本局鱼币交易。")
                    +(merchant.getBoolean("enchanting",false)?"\n请将装备拿在主手，护甲需先脱下。选择后显示本次概率、成本和失败后果。"
                    :merchant.getBoolean("selling",false)?"\n按钮显示单价；点击出售背包和副手的对应矿物，每次最多 "+shop.maxAmount()+" 个。":"\n按钮标注的是整份价格。");
            pending.put(id,dialog(id,merchant.getString("title",id),body,buttons));
        }
        for(String id:merchants.getKeys(false))if(merchants.getBoolean(id+".repair",false)) {
            StringBuilder body=new StringBuilder("将装备拿在主手，护甲需先脱下。按固定价格修满，以下单位为 🐟。\n\n");
            int column=0;
            for(var entry:shop.catalog().list("repair")) {
                body.append(labels.getOrDefault(entry.material().name(),entry.material().name()))
                        .append(" ").append(FishMoney.format(entry.price())).append(++column%2==0?"\n":"  /  ");
            }
            body.append("\n完好、初始及未列出的物品不扣款。");
            pending.put(id+"_repair",dialog(id+"_repair","装备修理",body.toString(),List.of(
                    button("修满主手装备","console_command","fishshop repair {player} hand"),button("返回工匠商店","open_dialog",id))));
        }
        var api=FancyDialogs.get();
        var ready=new LinkedHashMap<String,com.fancyinnovations.fancydialogs.api.Dialog>();
        for(var entry:pending.entrySet())ready.put(entry.getKey(),api.createDialog(json.fromJson(json.toJson(entry.getValue()),DialogData.class)));
        Path directory=Bukkit.getPluginManager().getPlugin("FancyDialogs").getDataFolder().toPath().resolve("data/dialogs");
        Files.createDirectories(directory);
        for(var entry:pending.entrySet()) {
            Path target=directory.resolve(entry.getKey()+".json");
            Path temp=Files.createTempFile(directory,"moyu-dialog-",".tmp");
            try {
                Files.writeString(temp,json.toJson(entry.getValue())+"\n");
                Files.move(temp,target,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
            }finally{Files.deleteIfExists(temp);}
        }
        for(var entry:ready.entrySet()) {
            var old=api.getDialogRegistry().get(entry.getKey());
            if(old!=null)for(UUID viewer:new HashSet<>(old.getViewers())) {
                var player=Bukkit.getPlayer(viewer);if(player!=null)old.close(player);
            }
            api.getDialogRegistry().register(entry.getValue());
        }
        shop.getLogger().info("Merchant dialogs refreshed: "+String.join(", ",ready.keySet()));
    }
    private static Map<String,Object> button(String label,String action,String value) {
        var result=new LinkedHashMap<String,Object>();
        result.put("label",label);result.put("width",185);
        result.put("actions",List.of(Map.of("name",action,"data",value)));return result;
    }
    private static Map<String,Object> dialog(String id,String title,String body,List<Map<String,Object>> buttons) {
        var result=new LinkedHashMap<String,Object>();
        result.put("id",id);result.put("title",title);result.put("canCloseWithEscape",true);
        result.put("body",List.of(Map.of("text",body)));result.put("buttons",buttons);
        result.put("exitAction",Map.of("label","关闭","actions",List.of()));result.put("columns",2);return result;
    }
}
