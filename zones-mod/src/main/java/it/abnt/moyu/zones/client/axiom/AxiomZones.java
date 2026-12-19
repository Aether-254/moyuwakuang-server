package it.abnt.moyu.zones.client.axiom;

import com.moulberry.axiom.editor.EditorUI;
import com.moulberry.axiom.tools.ToolManager;
import com.moulberry.axiomclientapi.service.RegionProvider;
import com.moulberry.axiomclientapi.service.ToolRegistryService;
import com.moulberry.axiomclientapi.service.ToolService;
import it.abnt.moyu.zones.client.ClientState;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.LoggerFactory;
import java.util.ServiceLoader;

/** Version-specific Axiom integration is contained in this package. */
public final class AxiomZones {
    static ToolService tools;
    static RegionProvider regions;
    private static boolean ready;
    private static String dimension;
    private AxiomZones() {}

    public static void initialize() {
        if (!FabricLoader.getInstance().isModLoaded("axiom")) return;
        String version=FabricLoader.getInstance().getModContainer("axiom").orElseThrow().getMetadata().getVersion().getFriendlyString();
        if (!version.equals("6.1.5")) {
            LoggerFactory.getLogger("moyu_zones").warn("Axiom {} is unsupported; this adapter requires 6.1.5",version);
            return;
        }
        try {
            tools=ServiceLoader.load(ToolService.class).findFirst().orElseThrow();
            regions=ServiceLoader.load(RegionProvider.class).findFirst().orElseThrow();
            var registry=ServiceLoader.load(ToolRegistryService.class).findFirst().orElseThrow();
            for(var mode:ZoneTool.Mode.values()) registry.register(new ZoneTool(mode));
            ready=true;
            LoggerFactory.getLogger("moyu_zones").info("Moyu Zones 0.3.2: registered five Axiom 6.1.5 tools; protocol v5");
        } catch (RuntimeException|LinkageError e) {
            LoggerFactory.getLogger("moyu_zones").error("Could not initialize Axiom tool integration",e);
        }
    }

    public static boolean ready() { return ready; }
    public static boolean active() { return ready && EditorUI.isActive(); }
    public static boolean editorCanEdit() { return active() && com.moulberry.axiom.AxiomClient.isAxiomActive(); }

    public static void open() {
        if (!ready) { ClientState.feedback("需要 Axiom 6.1.5 才能打开集成工具",true);return; }
        EditorUI.enable();
        var list=ToolManager.getTools();
        for(int i=0;i<list.size();i++) if(list.get(i).name().equals(ZoneTool.Mode.BOX.title)) {
            ToolManager.setCurrentToolIndex(i);
            ToolManager.setToolSelected(true);
            return;
        }
    }

    public static void tick() {
        if(!ready)return;
        String current=ClientState.dim();
        if(!current.equals(dimension)) {
            dimension=current;
            for(var tool:ZoneTool.instances) tool.reset();
            var mc=net.minecraft.client.Minecraft.getInstance();
            if(mc.player!=null) ClientState.sliceY=mc.player.getBlockY();
        }
    }

    public static void disconnect() {
        if(!ready)return;
        dimension=null;
        for(var tool:ZoneTool.instances) tool.reset();
    }
}
