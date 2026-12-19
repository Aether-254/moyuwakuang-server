package it.abnt.moyu.zones.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.StringArgumentType;
import it.abnt.moyu.zones.MoyuZones;
import it.abnt.moyu.zones.Net;
import it.abnt.moyu.zones.ZoneType;
import it.abnt.moyu.zones.client.axiom.AxiomZones;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.*;

public final class MoyuZonesClient implements ClientModInitializer {
    @Override public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(Net.Sync.TYPE,(payload,ctx)->ClientState.onSync(payload));
        ClientPlayNetworking.registerGlobalReceiver(Net.Receipt.TYPE,(payload,ctx)->ClientState.onReceipt(payload));
        ClientPlayConnectionEvents.DISCONNECT.register((handler,client)->{ClientState.reset();AxiomZones.disconnect();});
        AxiomZones.initialize();
        KeyMapping.Category cat=KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MoyuZones.ID,"main"));
        KeyMapping open=KeyBindingHelper.registerKeyBinding(new KeyMapping("key.moyu_zones.map",InputConstants.Type.KEYSYM,GLFW.GLFW_KEY_M,cat));
        ClientTickEvents.START_CLIENT_TICK.register(mc->{
            if(mc.level==null||mc.player==null)return;
            ClientState.tick();AxiomZones.tick();
            while(open.consumeClick())if(mc.screen==null)AxiomZones.open();
        });
        ClientCommandRegistrationCallback.EVENT.register((d,ctx)->{
            d.register(literal("moyuzone").executes(c->{AxiomZones.open();return 1;})
                .then(literal("resync").executes(c->{ClientState.resync();return 1;}))
                .then(literal("undo").executes(c->{ClientState.undo(false);return 1;}))
                .then(literal("redo").executes(c->{ClientState.undo(true);return 1;}))
                .then(literal("cancel").executes(c->{ClientState.cancelJob();return 1;}))
                .then(literal("status").executes(c->{c.getSource().sendFeedback(Component.literal(
                    "Moyu Zones 0.3.2 | Axiom="+AxiomZones.ready()+" | protocolV5="+ClientPlayNetworking.canSend(Net.Request.TYPE)
                    +" | sync="+ClientState.revision+" | "+ClientState.status));return 1;})));
            d.register(literal("/type").then(argument("type",StringArgumentType.word()).suggests((c,b)->{
                for(String type:new String[]{"env","breakable_and_reset","breakable","ores"})b.suggest(type);return b.buildFuture();
            }).executes(c->{
                String type=StringArgumentType.getString(c,"type");
                if(!java.util.List.of("env","breakable_and_reset","breakable","ores").contains(type))return 0;
                ClientState.baseType=type;return 1;
            })));
            d.register(literal("/type2").then(literal("deep").executes(c->{ClientState.setType(ZoneType.ORES_DEEP);return 1;}))
                .then(literal("shallow").executes(c->{ClientState.setType(ZoneType.ORES_SHALLOW);return 1;})));
            d.register(literal("/select").then(literal("include").executes(c->{ClientState.setSourceFilter(-1);return 1;}))
                .then(literal("empty").executes(c->{ClientState.setSourceFilter(0);return 1;}))
                .then(literal("match").then(argument("type",StringArgumentType.word()).suggests((c,b)->{
                    for(ZoneType type:ZoneType.values())b.suggest(type.key);return b.buildFuture();
                }).executes(c->{
                    String key=StringArgumentType.getString(c,"type");
                    for(ZoneType type:ZoneType.values())if(type.key.equals(key)){ClientState.setSourceFilter(type.id);return 1;}
                    c.getSource().sendError(Component.literal("无效原类型，请使用命令补全"));return 0;
                })))
                .then(literal("exclude").executes(c->{ClientState.setSourceFilter(-1);ClientState.include=false;return 1;})));
            d.register(literal("/view").executes(c->{ClientState.overlay=!ClientState.overlay;return 1;}));
        });
    }
}
