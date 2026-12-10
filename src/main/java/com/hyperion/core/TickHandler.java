package com.hyperion.core;

import java.util.EnumSet;
import cpw.mods.fml.common.ITickHandler;
import cpw.mods.fml.common.TickType;
import com.hyperion.render.gl.GpuTimers;
import com.hyperion.render.lod.LodGenerator;

public class TickHandler implements ITickHandler {

    private static final EnumSet<TickType> TICKS = EnumSet.of(TickType.RENDER, TickType.SERVER, TickType.CLIENT);

    @Override
    public void tickStart(EnumSet<TickType> type, Object... tickData) {
        if (type.contains(TickType.RENDER)) {
            HyperionStats.onClientFrame();
            CpuTimers.beginFrame();
            VanillaLock.enforce();
            GpuTimers.beginFrame();
        }
        if (type.contains(TickType.SERVER)) {
            HyperionStats.onServerTickStart();
        }
        if (type.contains(TickType.CLIENT)) {
            CpuTimers.clientTickStart();
        }
    }

    @Override
    public void tickEnd(EnumSet<TickType> type, Object... tickData) {
        if (type.contains(TickType.RENDER)) {
            GpuTimers.endFrame();
            CpuTimers.drawF3(GpuTimers.f3BottomY());
        }
        if (type.contains(TickType.SERVER)) {
            HyperionStats.onServerTickEnd();
            if (HyperionConfig.lodGenMode != 0) LodGenerator.serverTick();
        }
        if (type.contains(TickType.CLIENT)) {
            CpuTimers.clientTickEnd();
        }
    }

    @Override
    public EnumSet<TickType> ticks() {
        return TICKS;
    }

    @Override
    public String getLabel() {
        return "Hyperion152Tick";
    }
}