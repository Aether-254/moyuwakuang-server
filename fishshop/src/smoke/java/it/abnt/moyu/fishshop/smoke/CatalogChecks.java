package it.abnt.moyu.fishshop.smoke;

import it.abnt.moyu.fishshop.*;
import org.bukkit.Material;
import org.bukkit.potion.PotionType;
import java.nio.file.*;

/** Material validation requires Paper's live registry, so these run inside isolated Paper. */
final class CatalogChecks {
    static int run(Path directory) throws Exception {
        Files.createDirectories(directory);Path file=directory.resolve("catalog-test.yml");
        try(var stream=FishShop.class.getResourceAsStream("/prices.yml")){Files.copy(stream,file,StandardCopyOption.REPLACE_EXISTING);}
        String initial=Files.readString(file);var catalog=new Catalog(file);
        require(catalog.list("shop").size()==35,"35 products");
        require(catalog.list("repair").size()==20,"20 repair prices");
        require(catalog.find("shop","gcarrot").material()==Material.GOLDEN_CARROT,"carrot material");
        require(catalog.find("shop","fire_resistance").potion()==PotionType.FIRE_RESISTANCE,"fire potion");
        require(catalog.find("shop","healing").potion()==PotionType.HEALING,"healing potion");
        require(catalog.find("shop","night_vision").potion()==PotionType.NIGHT_VISION,"night potion");
        require(catalog.find("shop","slow_falling").potion()==PotionType.SLOW_FALLING,"slow falling potion");
        require(catalog.find("shop","rocket").flight()==1,"rocket duration");
        require(catalog.find("shop","WATER_BUCKET")==null&&catalog.find("shop","ENCHANTED_GOLDEN_APPLE")==null,"no water or enchanted apple");
        reject(()->catalog.find("shop","POTION"));
        catalog.modify("shop","healing","0.25");catalog.modify("shop","rocket","0.03");
        catalog.modify("repair","DIAMOND_PICKAXE","0.50");catalog.reload();
        require(catalog.find("shop","healing").potion()==PotionType.HEALING&&catalog.find("shop","healing").price()==25,"potion metadata survives price update");
        require(catalog.find("shop","rocket").flight()==1,"rocket metadata survives price update");
        require(catalog.find("repair","diamond_pickaxe").price()==50&&catalog.find("shop","diamond_pickaxe").price()==200,"repair price independent from purchase");
        for(String invalid:new String[]{initial.replace("potion: HEALING","potion: TYPO"),
                initial.replace("flight: 1","flight: 4"),initial.replace("flight: 1","flight: 1.5"),
                initial.replace("material: POTION, potion: HEALING","material: BREAD, potion: HEALING")}) {
            Files.writeString(file,invalid);reject(catalog::reload);
            require(catalog.find("shop","healing").price()==25,"invalid reload preserves active catalog");
        }
        Files.writeString(file,"sell: {}\nshop:\n  bread: {material: BREAD, price: '0.02'}\n");
        catalog.reload();require(catalog.list("repair").isEmpty()&&catalog.find("shop","bread").potion()==null,"old catalog supported");
        return 22;
    }
    private interface Work {void run() throws Exception;}
    private static void reject(Work work) throws Exception {
        try{work.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("Invalid config accepted");
    }
    private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
