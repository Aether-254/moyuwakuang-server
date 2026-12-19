package it.abnt.moyu.zones.smoke;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import java.nio.file.*;
import org.slf4j.LoggerFactory;

/** Observes server-side shop tests and captures generated dialogs in the isolated QA client. */
final class ShopClientSmoke {
    private int ticks,stage,wait;
    private final String[] dialogs={"tadiao","restaurant","kuanggong","tiejiang","maoxianjia","gongjiang","feixing","gongjiang_repair","shoukuang","fumo","fumo-menu","fumo-quote","fumo-broken"};
    void start(){ClientTickEvents.END_CLIENT_TICK.register(this::tick);}
    private void tick(Minecraft mc){
        if(mc.level==null||mc.player==null)return;
        try {
            if(!mc.gameDirectory.getName().equals("run-axiom-check")||mc.getCurrentServer()==null||!"127.0.0.1:25567".equals(mc.getCurrentServer().ip))
                throw new IllegalStateException("Isolated QA client/server required");
            mc.options.pauseOnLostFocus=false;mc.options.framerateLimit().set(30);mc.options.renderDistance().set(4);
            mc.getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
            if(++ticks>2400)throw new IllegalStateException("Shop QA timeout");
            Path report=mc.gameDirectory.toPath().resolve("../../local/build-server-check-20261107/plugins/MoyuFishShopSmoke/result.json").normalize();
            if(!Files.exists(report))return;
            String result=Files.readString(report);
            if(result.contains("\"passed\":false"))throw new IllegalStateException("Server shop checks failed");
            if(!result.contains("\"passed\":true"))return;
            if(stage>=dialogs.length){LoggerFactory.getLogger("moyu_shop_client").info("SHOP_CLIENT_PASS");mc.stop();return;}
            if(wait++==0)mc.player.connection.sendCommand(dialogs[stage].startsWith("fumo-")?"shopqa "+dialogs[stage].substring(5):"dialog open "+dialogs[stage]);
            if(wait>=30){
                Screenshot.grab(mc.gameDirectory,"shop-"+dialogs[stage]+".png",mc.getMainRenderTarget(),1,ignored->{});
                stage++;wait=0;
            }
        }catch(Exception error){LoggerFactory.getLogger("moyu_shop_client").error("SHOP_CLIENT_FAIL",error);mc.stop();}
    }
}
