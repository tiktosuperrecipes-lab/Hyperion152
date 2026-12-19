package com.hyperion.render.lod;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;

/**
 * Colunas LOD de um chunk (16x16). Por coluna: superficie do topo (tipo/cor/luz), cor lateral,
 * base da copa (folhas), chao abaixo da copa ou fundo da agua, e flag de tronco.
 * Colunas geradas ao longe podem ser compactas (res > 1): uma amostra a cada res x res blocos.
 * Imutavel depois de entregue ao {@link LodStorage}.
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

    /** Origem do dado, em ordem crescente de prioridade. */
    public static final byte SRC_SURFACE = 1;
    public static final byte SRC_FEATURES = 2;
    public static final byte SRC_REAL = 4;

    private static final int COLOR_TOLERANCE = 3;

    public final int chunkX;
    public final int chunkZ;
    public byte source = SRC_REAL;
    /** Horario (s) em que o dado foi tirado do mundo; 0 = desconhecido. Um .mca salvo depois disso e mais novo. */
    volatile int stamp = 0;
    /** Falso se algum bioma era desconhecido ao ler do .mca (cores padrao). Nao e salvo. */
    boolean exactColors = true;
    /** Blocos por amostra (1, 8 ou 16). */
    public final int res;

    public final short[] topY;
    public final int[] topColor;
    public final byte[] topType;
    public final byte[] skyLight;
    public final int[] sideColor;
    /** Terreno natural: cor da rocha sob a camada de solo, com (espessura do solo + 1) no byte alto; 0 = sem camadas. */
    public final int[] deepColor;
    /** LEAVES: menor Y da copa. Outros tipos: igual a topY. */
    public final short[] canopyBottomY;
    /** LEAVES: topo do chao sob a copa. WATER: fundo. SOLID: igual a topY. -1 = sem chao. */
    public final short[] groundY;
    public final int[] groundColor;
    public final byte[] groundSky;
    public final byte[] flags;

    public LodColumnData(int chunkX, int chunkZ) {
        this(chunkX, chunkZ, 1);
    }

    LodColumnData(int chunkX, int chunkZ, int res) {
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        this.res = res;
        int n = (16 / res) * (16 / res);
        topY = new short[n]; topColor = new int[n]; topType = new byte[n]; skyLight = new byte[n];
        sideColor = new int[n]; deepColor = new int[n]; canopyBottomY = new short[n]; groundY = new short[n];
        groundColor = new int[n]; groundSky = new byte[n]; flags = new byte[n];
        for (int i = 0; i < n; i++) {
            topY[i] = -1;
            canopyBottomY[i] = -1;
            groundY[i] = -1;
        }
    }

    public int getIndex(int lx, int lz) {
        return (lz << 4) | (lx & 15);
    }

    /** Mesmos dados em outra resolucao: expande repetindo amostras, ou reduz pegando a do centro de cada celula. */
    LodColumnData resample(int newRes) {
        if (newRes == res) return this;
        LodColumnData d = new LodColumnData(chunkX, chunkZ, newRes);
        d.source = source;
        d.stamp = stamp;
        int dn = 16 / newRes, sn = 16 / res;
        for (int z = 0; z < dn; z++) for (int x = 0; x < dn; x++) {
            int i = z * dn + x;
            int s = ((z * newRes + newRes / 2) / res) * sn + (x * newRes + newRes / 2) / res;
            d.topY[i] = topY[s]; d.topColor[i] = topColor[s]; d.topType[i] = topType[s]; d.skyLight[i] = skyLight[s];
            d.sideColor[i] = sideColor[s]; d.deepColor[i] = deepColor[s]; d.canopyBottomY[i] = canopyBottomY[s]; d.groundY[i] = groundY[s];
            d.groundColor[i] = groundColor[s]; d.groundSky[i] = groundSky[s]; d.flags[i] = flags[s];
        }
        return d;
    }

    /** Verdadeiro se este dado atende a quem quer gerar {@code src} na resolucao {@code wantedRes}. */
    boolean covers(byte src, int wantedRes) {
        return source == SRC_REAL || (source >= src && res <= wantedRes);
    }

    /**
     * Mesmo terreno para a malha. A cor tolera a variacao de texturas animadas (agua) entre leituras do atlas;
     * {@code light}: compara tambem a luz (a do cliente e a do .mca diferem um pouco).
     */
    boolean sameAs(LodColumnData o, boolean colors, boolean light) {
        return res == o.res && sameDepths(deepColor, o.deepColor) && Arrays.equals(topY, o.topY) && Arrays.equals(topType, o.topType)
                && Arrays.equals(canopyBottomY, o.canopyBottomY) && Arrays.equals(groundY, o.groundY)
                && Arrays.equals(flags, o.flags)
                && (!light || (Arrays.equals(skyLight, o.skyLight) && Arrays.equals(groundSky, o.groundSky)))
                && (!colors || (sameColors(topColor, o.topColor) && sameColors(sideColor, o.sideColor)
                && sameColors(groundColor, o.groundColor) && sameColors(deepColor, o.deepColor)));
    }

    /** Espessura do solo sob o topo (blocos ate a rocha); -1 = sem camadas (lateral inteira com sideColor). */
    static int soilDepth(int deep) {
        return (deep >>> 24) - 1;
    }

    static int packDeep(int rgb, int depth) {
        return ((Math.min(depth, 254) + 1) << 24) | (rgb & 0xFFFFFF);
    }

    private static boolean sameDepths(int[] a, int[] b) {
        for (int i = 0; i < a.length; i++) if ((a[i] >>> 24) != (b[i] >>> 24)) return false;
        return true;
    }

    private static boolean sameColors(int[] a, int[] b) {
        for (int i = 0; i < a.length; i++) {
            if (a[i] == b[i]) continue;
            for (int s = 0; s < 24; s += 8) {
                if (Math.abs(((a[i] >> s) & 0xFF) - ((b[i] >> s) & 0xFF)) > COLOR_TOLERANCE) return false;
            }
        }
        return true;
    }

    int memoryBytes() {
        return 240 + topY.length * 26;
    }

    public void writeTo(DataOutputStream out) throws IOException {
        out.writeByte(source);
        out.writeByte(res);
        out.writeInt(stamp);
        for (int i = 0; i < topY.length; i++) {
            out.writeShort(topY[i]);
            out.writeInt(topColor[i]);
            out.writeByte(topType[i]);
            out.writeByte(skyLight[i]);
            out.writeInt(sideColor[i]);
            out.writeInt(deepColor[i]);
            out.writeShort(canopyBottomY[i]);
            out.writeShort(groundY[i]);
            out.writeInt(groundColor[i]);
            out.writeByte(groundSky[i]);
            out.writeByte(flags[i]);
        }
    }

    /** v5: sem origem/resolucao (so havia dados reais); v6: sem horario; v8: sem camadas de solo/rocha. */
    static LodColumnData readFrom(int cx, int cz, DataInputStream in, int version) throws IOException {
        byte src = version < 6 ? SRC_REAL : in.readByte();
        int res = version < 6 ? 1 : in.readByte();
        int stamp = version < 7 ? 0 : in.readInt();
        if (res != 1 && res != 8 && res != 16) throw new IOException("res=" + res);
        LodColumnData data = new LodColumnData(cx, cz, res);
        data.source = src;
        data.stamp = stamp;
        for (int i = 0; i < data.topY.length; i++) {
            data.topY[i] = in.readShort();
            data.topColor[i] = in.readInt();
            data.topType[i] = in.readByte();
            data.skyLight[i] = in.readByte();
            data.sideColor[i] = in.readInt();
            if (version >= 9) data.deepColor[i] = in.readInt();
            data.canopyBottomY[i] = in.readShort();
            data.groundY[i] = in.readShort();
            data.groundColor[i] = in.readInt();
            data.groundSky[i] = in.readByte();
            data.flags[i] = in.readByte();
        }
        return data;
    }
}
