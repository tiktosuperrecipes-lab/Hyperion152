package com.hyperion.asm.patch;

import java.util.List;
import com.hyperion.asm.ObfMappings;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Zoom (com.hyperion.core.Zoom): FOV da camera, sensibilidade do mouse e scroll da hotbar. */
public final class ZoomPatches {

    private static final String HOOK = "com/hyperion/core/Zoom";

    private ZoomPatches() {
    }

    public static byte[] transform(String rawName, String transformedName, byte[] bytes) {
        if (ObfMappings.isClass(rawName, transformedName, "bfq", "net.minecraft.client.renderer.EntityRenderer")) {
            return patchEntityRenderer(bytes);
        }
        if (ObfMappings.isClass(rawName, transformedName, "so", "net.minecraft.entity.player.InventoryPlayer")) {
            return patchInventoryPlayer(bytes);
        }
        return bytes;
    }

    @SuppressWarnings("unchecked")
    private static byte[] patchEntityRenderer(byte[] bytes) {
        ClassNode cn = AsmUtils.readClass(bytes);
        boolean modified = false;
        for (MethodNode mn : (List<MethodNode>) cn.methods) {
            boolean fov = ObfMappings.matchMethod(mn, "a", "func_78481_a", "getFOVModifier", "(FZ)F", "(FZ)F");
            AbstractInsnNode insn = mn.instructions.getFirst();
            while (insn != null) {
                AbstractInsnNode next = insn.getNext();
                if (fov && insn.getOpcode() == Opcodes.FRETURN) {
                    InsnList pre = new InsnList();
                    pre.add(new VarInsnNode(Opcodes.ILOAD, 2));
                    pre.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "hookFov", "(FZ)F"));
                    mn.instructions.insertBefore(insn, pre);
                    modified = true;
                } else if (insn.getOpcode() == Opcodes.GETFIELD) {
                    FieldInsnNode f = (FieldInsnNode) insn;
                    // Antes do deobf do FML as classes chegam com nomes notch (GameSettings = avy, mouseSensitivity = c).
                    boolean sens = "F".equals(f.desc) && (("avy".equals(f.owner) && "c".equals(f.name))
                            || (f.owner.endsWith("GameSettings")
                                && ("field_74341_c".equals(f.name) || "mouseSensitivity".equals(f.name))));
                    if (sens) {
                        mn.instructions.insert(insn, new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK,
                                "hookMouseSensitivity", "(F)F"));
                        modified = true;
                    }
                }
                insn = next;
            }
        }
        return modified ? AsmUtils.writeClass(cn, true) : bytes;
    }

    @SuppressWarnings("unchecked")
    private static byte[] patchInventoryPlayer(byte[] bytes) {
        ClassNode cn = AsmUtils.readClass(bytes);
        for (MethodNode mn : (List<MethodNode>) cn.methods) {
            if (!ObfMappings.matchMethod(mn, "c", "func_70453_c", "changeCurrentItem", "(I)V", "(I)V")) continue;
            InsnList head = new InsnList();
            LabelNode cont = new LabelNode();
            head.add(new VarInsnNode(Opcodes.ILOAD, 1));
            head.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "hookScroll", "(I)Z"));
            head.add(new JumpInsnNode(Opcodes.IFEQ, cont));
            head.add(new InsnNode(Opcodes.RETURN));
            head.add(cont);
            mn.instructions.insert(head);
            return AsmUtils.writeClass(cn, true);
        }
        return bytes;
    }
}
