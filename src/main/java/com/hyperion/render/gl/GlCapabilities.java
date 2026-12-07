package com.hyperion.render.gl;

import java.util.logging.Level;
import java.util.logging.Logger;
import com.hyperion.core.HyperionStats;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GLContext;

public final class GlCapabilities {

    private static final Logger LOG = Logger.getLogger("HyperionGL");

    private static boolean initialized = false;
    private static boolean gl33Supported = false;
    private static boolean gl43Supported = false;
    private static boolean multiDrawIndirect = false;
    private static boolean bufferStorage = false;
    private static String glVersion = "unknown";
    private static String glRenderer = "unknown";

    private GlCapabilities() {
    }

    public static void init() {
        if (initialized) {
            return;
        }
        initialized = true;

        try {
            ContextCapabilities caps = GLContext.getCapabilities();
            glVersion = GL11.glGetString(GL11.GL_VERSION);
            glRenderer = GL11.glGetString(GL11.GL_RENDERER);

            gl33Supported = caps.OpenGL33;
            gl43Supported = caps.OpenGL43;
            multiDrawIndirect = caps.OpenGL43 || caps.GL_ARB_multi_draw_indirect;
            bufferStorage = hasCapField(caps, "OpenGL44") || hasCapField(caps, "GL_ARB_buffer_storage");

            String tier;
            if (gl43Supported && multiDrawIndirect) {
                tier = "OpenGL 4.3+ (VAO+MDI)";
            } else if (gl33Supported) {
                tier = "OpenGL 3.3 (VAO+MultiDraw)";
            } else {
                tier = "Fallback Vanilla (<3.3)";
            }

            HyperionStats.glTierInfo = tier;
            LOG.log(Level.INFO, "[HyperionGL] GPU: " + glRenderer
                    + " | Driver GL: " + glVersion
                    + " | Tier: " + tier
                    + " | BufferStorage: " + bufferStorage);
        } catch (Throwable t) {
            gl33Supported = false;
            HyperionStats.glTierInfo = "Erro GL (Fallback Vanilla)";
            LOG.log(Level.WARNING, "[HyperionGL] Falha ao detectar capacidades OpenGL", t);
        }
    }

    private static boolean hasCapField(ContextCapabilities caps, String fieldName) {
        try {
            return ContextCapabilities.class.getField(fieldName).getBoolean(caps);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isGl33Supported() {
        if (!initialized) {
            init();
        }
        return gl33Supported;
    }

    public static boolean isGl43Supported() {
        return gl43Supported;
    }

    public static boolean hasMultiDrawIndirect() {
        return multiDrawIndirect;
    }

    public static boolean hasBufferStorage() {
        return bufferStorage;
    }

    public static String getGlVersion() {
        return glVersion;
    }

    public static String getGlRenderer() {
        return glRenderer;
    }
}