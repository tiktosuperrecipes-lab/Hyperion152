package com.hyperion.render.gl;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.ref.WeakReference;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

public class ShaderProgram {

    private static final Logger LOG = Logger.getLogger("HyperionGL");

    /** Programas vivos, para recompilar quando as opcoes de shader (defines) mudam. */
    private static final List<WeakReference<ShaderProgram>> LIVE = new ArrayList<WeakReference<ShaderProgram>>();

    private final String vertPath;
    private final String fragPath;
    private int programId;
    private final Map<String, Integer> uniformCache = new HashMap<String, Integer>();
    private String lastName;
    private int lastLoc = -1;
    private boolean valid;
    private boolean destroyed;

    public ShaderProgram(String vertResourcePath, String fragResourcePath) {
        this.vertPath = vertResourcePath;
        this.fragPath = fragResourcePath;
        this.programId = build(vertResourcePath, fragResourcePath);
        this.valid = programId != 0;
        synchronized (LIVE) {
            LIVE.add(new WeakReference<ShaderProgram>(this));
        }
    }

    /**
     * Recompila todos os programas vivos com os defines atuais ({@link ShaderDefines}). Precisa do contexto GL.
     * Um programa que falhar mantem a versao anterior. Retorna quantos foram recompilados.
     */
    public static int reloadAll() {
        List<ShaderProgram> progs = new ArrayList<ShaderProgram>();
        synchronized (LIVE) {
            for (int i = LIVE.size() - 1; i >= 0; i--) {
                ShaderProgram p = LIVE.get(i).get();
                if (p == null || p.destroyed) LIVE.remove(i);
                else progs.add(p);
            }
        }
        int n = 0;
        for (int i = 0; i < progs.size(); i++) {
            if (progs.get(i).reload()) n++;
        }
        GL20.glUseProgram(0);
        LOG.info("[HyperionGL] Shaders recompilados: " + n + "/" + progs.size());
        return n;
    }

    private boolean reload() {
        int prog = build(vertPath, fragPath);
        if (prog == 0) return false;
        if (programId != 0) GL20.glDeleteProgram(programId);
        programId = prog;
        valid = true;
        uniformCache.clear();
        lastName = null;
        lastLoc = -1;
        return true;
    }

    /** Compila e linka; retorna 0 (e registra o erro) em caso de falha. */
    private static int build(String vertResourcePath, String fragResourcePath) {
        int vertId = 0;
        int fragId = 0;
        int prog = 0;

        try {
            String vertSrc = readResource(vertResourcePath);
            String fragSrc = readResource(fragResourcePath);

            String defines = ShaderDefines.build();
            vertSrc = injectDefines(vertSrc, defines);
            fragSrc = injectDefines(fragSrc, defines);

            vertId = compileShader(GL20.GL_VERTEX_SHADER, vertSrc, vertResourcePath);
            fragId = compileShader(GL20.GL_FRAGMENT_SHADER, fragSrc, fragResourcePath);

            prog = GL20.glCreateProgram();
            GL20.glAttachShader(prog, vertId);
            GL20.glAttachShader(prog, fragId);
            GL20.glLinkProgram(prog);

            int linkStatus = GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS);
            if (linkStatus == GL11.GL_FALSE) {
                String info = GL20.glGetProgramInfoLog(prog, 4096);
                throw new IllegalStateException("Erro ao linkar shader: " + info);
            }
        } catch (Throwable t) {
            LOG.log(Level.SEVERE, "[HyperionGL] Falha ao criar ShaderProgram", t);
            if (prog != 0) {
                GL20.glDeleteProgram(prog);
                prog = 0;
            }
        } finally {
            if (vertId != 0) {
                GL20.glDeleteShader(vertId);
            }
            if (fragId != 0) {
                GL20.glDeleteShader(fragId);
            }
        }

        return prog;
    }

    /** Insere os defines logo apos a linha #version (antes de qualquer #include ja expandido). */
    private static String injectDefines(String src, String defines) {
        if (defines.length() == 0) return src;
        int v = src.indexOf("#version");
        if (v < 0) return defines + src;
        int eol = src.indexOf('\n', v);
        if (eol < 0) return src + '\n' + defines;
        return src.substring(0, eol + 1) + defines + src.substring(eol + 1);
    }

    public boolean isValid() {
        return valid && programId != 0;
    }

    public void bind() {
        if (valid) {
            GL20.glUseProgram(programId);
        }
    }

    public void unbind() {
        GL20.glUseProgram(0);
    }

    public int getUniformLocation(String name) {
        // Literais sao internadas: o mesmo uniform repetido por regiao (u_RegionOffset) nao passa pelo HashMap.
        if (name == lastName) {
            return lastLoc;
        }
        Integer cached = uniformCache.get(name);
        int loc;
        if (cached != null) {
            loc = cached.intValue();
        } else {
            loc = GL20.glGetUniformLocation(programId, name);
            uniformCache.put(name, Integer.valueOf(loc));
        }
        lastName = name;
        lastLoc = loc;
        return loc;
    }

    public void setUniform1i(String name, int v) {
        int loc = getUniformLocation(name);
        if (loc >= 0) {
            GL20.glUniform1i(loc, v);
        }
    }

    public void setUniform1f(String name, float v) {
        int loc = getUniformLocation(name);
        if (loc >= 0) {
            GL20.glUniform1f(loc, v);
        }
    }

    public void setUniform2f(String name, float x, float y) {
        int loc = getUniformLocation(name);
        if (loc >= 0) {
            GL20.glUniform2f(loc, x, y);
        }
    }

    public void setUniform3f(String name, float x, float y, float z) {
        int loc = getUniformLocation(name);
        if (loc >= 0) {
            GL20.glUniform3f(loc, x, y, z);
        }
    }

    public void setUniform4f(String name, float x, float y, float z, float w) {
        int loc = getUniformLocation(name);
        if (loc >= 0) {
            GL20.glUniform4f(loc, x, y, z, w);
        }
    }

    public void setUniformMatrix4(String name, FloatBuffer matrix16) {
        int loc = getUniformLocation(name);
        if (loc >= 0) {
            GL20.glUniformMatrix4(loc, false, matrix16);
        }
    }

    public void destroy() {
        destroyed = true;
        if (programId != 0) {
            GL20.glDeleteProgram(programId);
            valid = false;
        }
        uniformCache.clear();
        lastName = null;
    }

    private static int compileShader(int type, String source, String label) {
        int id = GL20.glCreateShader(type);
        GL20.glShaderSource(id, source);
        GL20.glCompileShader(id);

        int status = GL20.glGetShaderi(id, GL20.GL_COMPILE_STATUS);
        if (status == GL11.GL_FALSE) {
            String log = GL20.glGetShaderInfoLog(id, 4096);
            GL20.glDeleteShader(id);
            throw new IllegalStateException("Erro ao compilar shader " + label + ": " + log);
        }
        return id;
    }

    private static String readResource(String path) throws IOException {
        StringBuilder sb = new StringBuilder();
        appendResource(path, sb, new HashSet<String>());
        return sb.toString();
    }

    // Suporta #include "arquivo.glsl" (resolvido em /hyperion/shaders/lib/, cada arquivo uma vez).
    private static void appendResource(String path, StringBuilder sb, Set<String> included) throws IOException {
        InputStream in = ShaderProgram.class.getResourceAsStream(path);
        if (in == null) {
            throw new IOException("Shader nao encontrado no jar: " + path);
        }
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            String line;
            while ((line = reader.readLine()) != null) {
                String t = line.trim();
                if (t.startsWith("#include \"") && t.endsWith("\"") && t.length() > 11) {
                    String lib = "/hyperion/shaders/lib/" + t.substring(10, t.length() - 1);
                    if (included.add(lib)) {
                        appendResource(lib, sb, included);
                    }
                    continue;
                }
                sb.append(line).append('\n');
            }
        } finally {
            if (reader != null) {
                reader.close();
            } else {
                in.close();
            }
        }
    }
}