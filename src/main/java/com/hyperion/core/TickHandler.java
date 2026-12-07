package com.hyperion.core;

import java.util.EnumSet;
import cpw.mods.fml.common.ITickHandler;
import cpw.mods.fml.common.TickType;

public class TickHandler implements ITickHandler {

    private static final EnumSet<TickType> TICKS = EnumSet.of(TickType.RENDER, TickType.SERVER);

    @Override
    public void tickStart(EnumSet<TickType> type, Object... tickData) {
        if (type.contains(TickType.RENDER)) {
            HyperionStats.onClientFrame();
        }
        if (type.contains(TickType.SERVER)) {
            HyperionStats.onServerTickStart();
        }
    }

    @Override
    public void tickEnd(EnumSet<TickType> type, Object... tickData) {
        if (type.contains(TickType.SERVER)) {
            HyperionStats.onServerTickEnd();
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