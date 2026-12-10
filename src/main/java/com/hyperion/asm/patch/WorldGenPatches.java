package com.hyperion.asm.patch;

import java.util.List;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * IntCache e um cache global usado pelo calculo de biomas: duas threads nele corrompem os biomas uma da outra.
 * As threads do LodGenerator passam a usar um cache privado; para as demais nada muda.
 */
public final class WorldGenPatches {

    private static final String HOOK = "com/hyperion/render/lod/LodGenThread";

    private WorldGenPatches() {
    }

    @SuppressWarnings("unchecked")
    public static byte[] transform(String transformedName, byte[] bytes) {
        if (!"net.minecraft.world.gen.layer.IntCache".equals(transformedName)) return bytes;
        ClassNode cn = AsmUtils.readClass(bytes);
        for (MethodNode mn : (List<MethodNode>) cn.methods) {
            InsnList head = new InsnList();
            LabelNode vanilla = new LabelNode();
            if ("(I)[I".equals(mn.desc)) { // getIntCache
                head.add(new VarInsnNode(Opcodes.ILOAD, 0));
                head.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "hookGetIntCache", "(I)[I"));
                head.add(new InsnNode(Opcodes.DUP));
                head.add(new JumpInsnNode(Opcodes.IFNULL, vanilla));
                head.add(new InsnNode(Opcodes.ARETURN));
                head.add(vanilla);
                head.add(new InsnNode(Opcodes.POP));
            } else if ("()V".equals(mn.desc) && !mn.name.startsWith("<")) { // resetIntCache
                head.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "hookResetIntCache", "()Z"));
                head.add(new JumpInsnNode(Opcodes.IFEQ, vanilla));
                head.add(new InsnNode(Opcodes.RETURN));
                head.add(vanilla);
            } else {
                continue;
            }
            mn.instructions.insert(head);
        }
        return AsmUtils.writeClass(cn, true);
    }
}
