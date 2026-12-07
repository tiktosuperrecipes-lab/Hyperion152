package com.hyperion.asm.patch;

import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import com.hyperion.asm.ObfMappings;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

public final class AsmUtils {

    private AsmUtils() {
    }

    public static ClassNode readClass(byte[] bytes) {
        ClassNode cn = new ClassNode();
        ClassReader cr = new ClassReader(bytes);
        cr.accept(cn, 0);
        return cn;
    }

    public static byte[] writeClass(ClassNode cn, boolean computeFrames) {
        boolean useFrames = computeFrames && (cn.version & 0xFFFF) >= Opcodes.V1_6;
        int flags = useFrames ? (ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES) : ClassWriter.COMPUTE_MAXS;
        ClassWriter cw = new SafeClassWriter(flags);
        cn.accept(cw);
        return cw.toByteArray();
    }

    @SuppressWarnings("unchecked")
    public static MethodNode findMethod(ClassNode cn, String notchName, String srgName, String mcpName,
            String notchDesc, String mcpDesc) {
        List<MethodNode> methods = (List<MethodNode>) cn.methods;
        for (int i = 0, n = methods.size(); i < n; i++) {
            MethodNode mn = methods.get(i);
            if (ObfMappings.matchMethod(mn, notchName, srgName, mcpName, notchDesc, mcpDesc)) {
                return mn;
            }
        }
        return null;
    }

    public static void replaceWithStaticDelegate(MethodNode mn, String targetOwnerInternal,
            String targetMethodName, String targetDesc) {
        mn.instructions.clear();
        if (mn.localVariables != null) {
            mn.localVariables.clear();
        }
        if (mn.tryCatchBlocks != null) {
            mn.tryCatchBlocks.clear();
        }

        boolean isStatic = (mn.access & Opcodes.ACC_STATIC) != 0;
        int varIndex = isStatic ? 0 : 1;
        if (!isStatic) {
            mn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        }

        Type[] args = Type.getArgumentTypes(mn.desc);
        for (int i = 0; i < args.length; i++) {
            mn.instructions.add(new VarInsnNode(args[i].getOpcode(Opcodes.ILOAD), varIndex));
            varIndex += args[i].getSize();
        }

        mn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, targetOwnerInternal, targetMethodName, targetDesc));
        mn.instructions.add(new InsnNode(Type.getReturnType(mn.desc).getOpcode(Opcodes.IRETURN)));
    }

    public static void injectVoidHeadCancel(MethodNode mn, String hookOwnerInternal,
            String hookMethodName, String hookDesc) {
        InsnList insns = new InsnList();
        LabelNode continueLabel = new LabelNode();

        insns.add(new VarInsnNode(Opcodes.ALOAD, 0));
        insns.add(new MethodInsnNode(Opcodes.INVOKESTATIC, hookOwnerInternal, hookMethodName, hookDesc));
        insns.add(new JumpInsnNode(Opcodes.IFEQ, continueLabel));
        insns.add(new InsnNode(Opcodes.RETURN));
        insns.add(continueLabel);

        mn.instructions.insert(insns);
    }

    private static final class SafeClassWriter extends ClassWriter {

        private static final ConcurrentHashMap<String, String> SUPER_CACHE = new ConcurrentHashMap<String, String>();

        SafeClassWriter(int flags) {
            super(flags);
        }

        @Override
        protected String getCommonSuperClass(String type1, String type2) {
            if (type1 == null || type2 == null) {
                return "java/lang/Object";
            }
            if (type1.equals(type2)) {
                return type1;
            }
            if ("java/lang/Object".equals(type1) || "java/lang/Object".equals(type2)) {
                return "java/lang/Object";
            }
            try {
                Set<String> supers1 = new HashSet<String>();
                String cur = type1;
                while (cur != null) {
                    supers1.add(cur);
                    if ("java/lang/Object".equals(cur)) {
                        break;
                    }
                    cur = getSuperName(cur);
                }
                cur = type2;
                while (cur != null) {
                    if (supers1.contains(cur)) {
                        return cur;
                    }
                    if ("java/lang/Object".equals(cur)) {
                        break;
                    }
                    cur = getSuperName(cur);
                }
            } catch (Throwable ignored) {
            }
            return "java/lang/Object";
        }

        private static String getSuperName(String internalName) {
            String cached = SUPER_CACHE.get(internalName);
            if (cached != null) {
                return cached;
            }
            String sup = "java/lang/Object";
            InputStream in = null;
            try {
                ClassLoader cl = AsmUtils.class.getClassLoader();
                in = cl.getResourceAsStream(internalName + ".class");
                if (in != null) {
                    ClassReader cr = new ClassReader(in);
                    String s = cr.getSuperName();
                    if (s != null) {
                        sup = s;
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (in != null) {
                    try {
                        in.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
            SUPER_CACHE.putIfAbsent(internalName, sup);
            return sup;
        }
    }
}