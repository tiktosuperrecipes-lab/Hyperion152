package com.hyperion.core;

import java.util.Arrays;
import java.util.logging.Level;
import java.util.logging.Logger;
import com.google.common.eventbus.EventBus;
import com.google.common.eventbus.Subscribe;
import cpw.mods.fml.common.DummyModContainer;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.LoadController;
import cpw.mods.fml.common.ModMetadata;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.event.FMLPostInitializationEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.common.event.FMLServerStartingEvent;
import cpw.mods.fml.common.registry.TickRegistry;
import cpw.mods.fml.relauncher.Side;
import com.hyperion.render.lod.LodUpdates;

public class HyperionModContainer extends DummyModContainer {

    public static final String VERSION = "2.0.0";
    public static final Logger LOG = Logger.getLogger("Hyperion152");

    public HyperionModContainer() {
        super(new ModMetadata());
        ModMetadata meta = getMetadata();
        meta.modId = "hyperion152";
        meta.name = "Hyperion 1.5.2";
        meta.version = VERSION;
        meta.authorList = Arrays.asList("Hyperion");
        meta.description = "OpenGL 3.3+, otimizacoes CPU/IA, Chunk IO assincrono e LODs para MC 1.5.2.";
    }

    @Override
    public boolean registerBus(EventBus bus, LoadController controller) {
        bus.register(this);
        return true;
    }

    @Subscribe
    public void preInit(FMLPreInitializationEvent event) {
        HyperionConfig.loadEarly(HyperionCorePlugin.mcLocation);
        LOG.log(Level.INFO, "[Hyperion152] v" + VERSION + " PreInit concluido (runtimeDeobf=" + HyperionCorePlugin.runtimeDeobf + ")");
    }

    @Subscribe
    public void init(FMLInitializationEvent event) {
        TickHandler handler = new TickHandler();
        TickRegistry.registerTickHandler(handler, Side.SERVER);
        if (FMLCommonHandler.instance().getSide() == Side.CLIENT) {
            TickRegistry.registerTickHandler(handler, Side.CLIENT);
            Zoom.register();
            LodUpdates.register();
        }
    }

    @Subscribe
    public void postInit(FMLPostInitializationEvent event) {
        LOG.log(Level.INFO, "[Hyperion152] v" + VERSION + " pronto. Modulos ativos: CPU="
                + HyperionConfig.enableCpuOpts
                + ", Chunks=" + HyperionConfig.enableChunkOpts
                + ", GL=" + HyperionConfig.enableGlRenderer
                + ", LOD=" + HyperionConfig.enableLodRenderer);
    }

    @Subscribe
    public void serverStarting(FMLServerStartingEvent event) {
        event.registerServerCommand(new CommandHyperion());
    }
}