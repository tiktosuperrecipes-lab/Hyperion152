package com.hyperion.render.lod;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/**
 * Colunas LOD de um chunk (16x16). Por coluna: superficie do topo (tipo/cor/luz), cor lateral,
 * base da copa (folhas), chao abaixo da copa ou fundo da agua, e flag de tronco.
 */
public class LodColumnData {

    public static final byte TYPE_EMPTY = 0;
    public static final byte TYPE_SOLID = 1;
    public static final byte TYPE_WATER = 2;
    public static final byte TYPE_LEAVES = 3;

    /** Coluna de folhas com tronco abaixo da copa (groundColor guarda a cor do tronco). */
    public static final byte FLAG_TRUNK = 1;
    /** Bloco solido suspenso (pas, letreiro, passarela): camada [canopyBottomY, topY] com vao iluminado embaixo. */
    public static final byte FLAG_FLOAT = 2;

    public final int chunkX;
    public final int chunkZ;

    public final short[] topY = new short[256];
    public final int[] topColor = new int[256];
    public final byte[] topType = new byte[256];
    public final byte[] skyLight = new byte[256];
    public final int[] sideColor = new int[256];
    /** LEAVES: menor Y da copa. Outros tipos: igual a topY. */
    public final short[] canopyBottomY = new short[256];
    /** LEAVES: topo do chao sob a copa. WATER: fundo. SOLID: igual a topY. -1 = sem chao. */
    public final short[] groundY = new short[256];
    public final int[] groundColor = new int[256];
    public final byte[] groundSky = new byte[256];
    public final byte[] flags = new byte[256];

    public LodColumnData(int chunkX, int chunkZ) {
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        for (int i = 0; i < 256; i++) {
            topY[i] = -1;
            canopyBottomY[i] = -1;
            groundY[i] = -1;
        }
    }

    public int getIndex(int lx, int lz) {
        return (lz << 4) | (lx & 15);
    }

    public void writeTo(DataOutputStream out) throws IOException {
        for (int i = 0; i < 256; i++) {
            out.writeShort(topY[i]);
            out.writeInt(topColor[i]);
            out.writeByte(topType[i]);
            out.writeByte(skyLight[i]);
            out.writeInt(sideColor[i]);
            out.writeShort(canopyBottomY[i]);
            out.writeShort(groundY[i]);
            out.writeInt(groundColor[i]);
            out.writeByte(groundSky[i]);
            out.writeByte(flags[i]);
        }
    }

    public static LodColumnData readFrom(int cx, int cz, DataInputStream in) throws IOException {
        LodColumnData data = new LodColumnData(cx, cz);
        for (int i = 0; i < 256; i++) {
            data.topY[i] = in.readShort();
            data.topColor[i] = in.readInt();
            data.topType[i] = in.readByte();
            data.skyLight[i] = in.readByte();
            data.sideColor[i] = in.readInt();
            data.canopyBottomY[i] = in.readShort();
            data.groundY[i] = in.readShort();
            data.groundColor[i] = in.readInt();
            data.groundSky[i] = in.readByte();
            data.flags[i] = in.readByte();
        }
        return data;
    }
}
