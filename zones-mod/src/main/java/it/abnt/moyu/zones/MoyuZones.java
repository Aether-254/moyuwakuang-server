package it.abnt.moyu.zones;

import com.mojang.brigadier.Command;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

/** Common entrypoint: runs on the integrated server in single player and on any host with the mod. */
public final class MoyuZones implements ModInitializer {
    public static final String ID = "moyu_zones";

    private static ZoneServer zones;

    @Override
    public void onInitialize() {
        Net.register();
        ServerLifecycleEvents.SERVER_STARTED.register(server -> zones = new ZoneServer(server));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (zones != null) zones.save();
            zones = null;
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (zones != null) zones.tick();
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (zones != null) zones.sendAll(handler.getPlayer());
        });
        ServerPlayNetworking.registerGlobalReceiver(Net.Edit.TYPE, (payload, ctx) -> {
            if (zones != null) zones.handle(ctx.player(), payload);
        });
        ServerPlayNetworking.registerGlobalReceiver(Net.Request.TYPE, (payload, ctx) -> {
            if (zones != null) zones.handleRequest(ctx.player(), payload);
        });
        ServerPlayNetworking.registerGlobalReceiver(Net.LegacyRequest.TYPE, (payload, ctx) -> {
            if (zones != null) zones.handleRequest(ctx.player(), payload.request());
        });
        ServerPlayNetworking.registerGlobalReceiver(Net.V3Request.TYPE, (payload, ctx) -> {
            if (zones != null) zones.handleRequest(ctx.player(), payload.request());
        });
        ServerPlayNetworking.registerGlobalReceiver(Net.V4Request.TYPE, (payload, ctx) -> {
            if (zones != null) zones.handleRequest(ctx.player(), payload.request());
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, ctx, env) -> dispatcher.register(
                Commands.literal("moyuzones").then(Commands.literal("stats").executes(c -> {
                    String s = zones == null ? "未加载" : zones.stats();
                    c.getSource().sendSuccess(() -> Component.literal("区域方块数：" + s), false);
                    return Command.SINGLE_SUCCESS;
                }))));
    }
}
