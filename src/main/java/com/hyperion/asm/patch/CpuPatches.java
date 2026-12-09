package com.hyperion.asm.patch;

import java.lang.reflect.Field;
import com.hyperion.asm.ObfMappings;
import com.hyperion.core.HyperionConfig;
import com.hyperion.opt.cpu.AiOptimizer;
import net.minecraft.entity.EntityLiving;
import net.minecraft.pathfinding.PathNavigate;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

public final class CpuPatches {

    private static volatile Field pathNavEntityField;
    private static volatile boolean pathNavFieldChecked = false;

    private CpuPatches() {
    }

    public static byte[] transform(String rawName, String transformedName, byte[] bytes) {
        if (ObfMappings.isClass(rawName, transformedName, "ng", "net.minecraft.entity.EntityLiving")
                && HyperionConfig.enableEntityActivation) {
            return patchEntityLiving(bytes);
        }
        if (ObfMappings.isClass(rawName, transformedName, "px", "net.minecraft.pathfinding.PathNavigate")
                && HyperionConfig.enableAiThrottling) {
            return patchPathNavigate(bytes);
        }
        if (ObfMappings.isClass(rawName, transformedName, "aab", "net.minecraft.world.World")) {
            return patchWorld(bytes);
        }
        return bytes;
    }

    private static byte[] patchEntityLiving(byte[] bytes) {
        ClassNode cn = AsmUtils.readClass(bytes);
        boolean modified = false;

        MethodNode aiTasks = AsmUtils.findMethod(cn, "bo", "func_70619_bc", "updateAITasks", "()V", "()V");
        if (aiTasks != null) {
            AsmUtils.injectVoidHeadCancel(aiTasks,
                    "com/hyperion/opt/cpu/EntityActivation",
                    "shouldSkipAI",
                    "(Lnet/minecraft/entity/EntityLiving;)Z");
            modified = true;
        }

        MethodNode actionState = AsmUtils.findMethod(cn, "bq", "func_70626_be", "updateEntityActionState", "()V", "()V");
        if (actionState != null) {
            AsmUtils.injectVoidHeadCancel(actionState,
                    "com/hyperion/opt/cpu/EntityActivation",
                    "shouldSkipAI",
                    "(Lnet/minecraft/entity/EntityLiving;)Z");
            modified = true;
        }

        return modified ? AsmUtils.writeClass(cn, true) : bytes;
    }

    private static byte[] patchPathNavigate(byte[] bytes) {
        ClassNode cn = AsmUtils.readClass(bytes);
        MethodNode tryMove = AsmUtils.findMethod(cn,
                "a", "func_75492_a", "tryMoveToXYZ", "(DDDF)Z", "(DDDF)Z");
        if (tryMove == null) {
            return bytes;
        }

        InsnList head = new InsnList();
        LabelNode cont = new LabelNode();
        head.add(new VarInsnNode(Opcodes.ALOAD, 0));
        head.add(new VarInsnNode(Opcodes.DLOAD, 1));
        head.add(new VarInsnNode(Opcodes.DLOAD, 3));
        head.add(new VarInsnNode(Opcodes.DLOAD, 5));
        head.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                "com/hyperion/asm/patch/CpuPatches", "hookCanAttemptPath",
                "(Lnet/minecraft/pathfinding/PathNavigate;DDD)Z"));
        head.add(new JumpInsnNode(Opcodes.IFNE, cont));
        head.add(new InsnNode(Opcodes.ICONST_0));
        head.add(new InsnNode(Opcodes.IRETURN));
        head.add(cont);
        tryMove.instructions.insert(head);

        AbstractInsnNode insn = tryMove.instructions.getFirst();
        while (insn != null) {
            AbstractInsnNode next = insn.getNext();
            if (insn.getOpcode() == Opcodes.IRETURN) {
                InsnList tail = new InsnList();
                tail.add(new VarInsnNode(Opcodes.ALOAD, 0));
                tail.add(new VarInsnNode(Opcodes.DLOAD, 1));
                tail.add(new VarInsnNode(Opcodes.DLOAD, 3));
                tail.add(new VarInsnNode(Opcodes.DLOAD, 5));
                tail.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "com/hyperion/asm/patch/CpuPatches", "hookRecordPath",
                        "(ZLnet/minecraft/pathfinding/PathNavigate;DDD)Z"));
                tryMove.instructions.insertBefore(insn, tail);
            }
            insn = next;
        }

        return AsmUtils.writeClass(cn, true);
    }

    private static byte[] patchWorld(byte[] bytes) {
        ClassNode cn = AsmUtils.readClass(bytes);
        boolean modified = false;

        MethodNode getBoxes = AsmUtils.findMethod(cn,
                "a", "func_72945_a", "getCollidingBoundingBoxes",
                "(Lmp;Laqx;)Ljava/util/List;",
                "(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/AxisAlignedBB;)Ljava/util/List;");
        if (getBoxes != null) {
            AsmUtils.replaceWithStaticDelegate(getBoxes,
                    "com/hyperion/opt/cpu/CollisionHelper",
                    "getCollidingBoundingBoxes",
                    "(Lnet/minecraft/world/World;Lnet/minecraft/entity/Entity;Lnet/minecraft/util/AxisAlignedBB;)Ljava/util/List;");
            modified = true;
        }

        MethodNode lightUpdate = AsmUtils.findMethod(cn,
                "c", "func_72936_c", "updateLightByType",
                "(Laam;III)V",
                "(Lnet/minecraft/world/EnumSkyBlock;III)V");
        if (lightUpdate != null) {
            AsmUtils.replaceWithStaticDelegate(lightUpdate,
                    "com/hyperion/opt/cpu/LightOptimizer",
                    "updateLightByTypeVoid",
                    "(Lnet/minecraft/world/World;Lnet/minecraft/world/EnumSkyBlock;III)V");
            modified = true;
        }

        if (HyperionConfig.enableFastEntityLists) {
            MethodNode updateEntities = AsmUtils.findMethod(cn, "h", "func_72939_s", "updateEntities", "()V", "()V");
            if (updateEntities != null && redirectRemoveAll(updateEntities)) {
                modified = true;
            }
        }

        return modified ? AsmUtils.writeClass(cn, false) : bytes;
    }

    /** List.removeAll(Collection) -> ListOps.removeAll(List, Collection): mesma pilha, O(n) em vez de O(n*m). */
    private static boolean redirectRemoveAll(MethodNode mn) {
        boolean changed = false;
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn.getOpcode() != Opcodes.INVOKEINTERFACE) continue;
            MethodInsnNode m = (MethodInsnNode) insn;
            if ("java/util/List".equals(m.owner) && "removeAll".equals(m.name)
                    && "(Ljava/util/Collection;)Z".equals(m.desc)) {
                MethodInsnNode repl = new MethodInsnNode(Opcodes.INVOKESTATIC, "com/hyperion/opt/cpu/ListOps",
                        "removeAll", "(Ljava/util/List;Ljava/util/Collection;)Z");
                mn.instructions.set(m, repl);
                insn = repl;
                changed = true;
            }
        }
        return changed;
    }

    public static boolean hookCanAttemptPath(PathNavigate nav, double x, double y, double z) {
        EntityLiving entity = getNavEntity(nav);
        return AiOptimizer.canAttemptPath(entity, (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
    }

    public static boolean hookRecordPath(boolean result, PathNavigate nav, double x, double y, double z) {
        EntityLiving entity = getNavEntity(nav);
        AiOptimizer.recordPathResult(entity, (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z), result);
        return result;
    }

    private static EntityLiving getNavEntity(PathNavigate nav) {
        if (!pathNavFieldChecked) {
            synchronized (CpuPatches.class) {
                if (!pathNavFieldChecked) {
                    String[] names = new String[] { "theEntity", "field_75515_a" };
                    for (int i = 0; i < names.length; i++) {
                        try {
                            Field f = PathNavigate.class.getDeclaredField(names[i]);
                            f.setAccessible(true);
                            pathNavEntityField = f;
                            break;
                        } catch (Throwable ignored) {
                        }
                    }
                    pathNavFieldChecked = true;
                }
            }
        }
        if (pathNavEntityField != null) {
            try {
                return (EntityLiving) pathNavEntityField.get(nav);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }
}