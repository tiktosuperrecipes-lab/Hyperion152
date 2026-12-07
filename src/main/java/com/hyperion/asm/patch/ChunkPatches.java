package com.hyperion.asm.patch;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Set;
import com.hyperion.asm.ObfMappings;
import com.hyperion.core.HyperionConfig;
import com.hyperion.opt.chunk.AsyncChunkIO;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

public final class ChunkPatches {

    private static volatile Field pendingSetField;
    private static volatile Object syncLockMarker;
    private static volatile Method checkedReadMethod;
    private static volatile boolean anvilReflectionDone = false;

    private ChunkPatches() {
    }

    public static byte[] transform(String rawName, String transformedName, byte[] bytes) {
        if (ObfMappings.isClass(rawName, transformedName, "acj", "net.minecraft.world.chunk.storage.AnvilChunkLoader")) {
            return patchAnvilChunkLoader(bytes);
        }
        if (ObfMappings.isClass(rawName, transformedName, "iy", "net.minecraft.world.gen.ChunkProviderServer")) {
            return patchChunkProviderServer(bytes);
        }
        if (ObfMappings.isClass(rawName, transformedName, "iw", "net.minecraft.server.management.PlayerManager")) {
            return patchPlayerManager(bytes);
        }
        return bytes;
    }

    private static byte[] patchAnvilChunkLoader(byte[] bytes) {
        ClassNode cn = AsmUtils.readClass(bytes);
        boolean modified = false;

        MethodNode loadChunk = AsmUtils.findMethod(cn,
                "a", "func_75815_a", "loadChunk",
                "(Laab;II)Labw;",
                "(Lnet/minecraft/world/World;II)Lnet/minecraft/world/chunk/Chunk;");
        if (loadChunk != null) {
            InsnList head = new InsnList();
            LabelNode missLabel = new LabelNode();
            head.add(new VarInsnNode(Opcodes.ALOAD, 0));
            head.add(new VarInsnNode(Opcodes.ALOAD, 1));
            head.add(new VarInsnNode(Opcodes.ILOAD, 2));
            head.add(new VarInsnNode(Opcodes.ILOAD, 3));
            head.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                    "com/hyperion/asm/patch/ChunkPatches",
                    "hookTryAsyncLoad",
                    "(Lnet/minecraft/world/chunk/storage/AnvilChunkLoader;Lnet/minecraft/world/World;II)Lnet/minecraft/world/chunk/Chunk;"));
            head.add(new InsnNode(Opcodes.DUP));
            head.add(new JumpInsnNode(Opcodes.IFNULL, missLabel));
            head.add(new InsnNode(Opcodes.ARETURN));
            head.add(missLabel);
            head.add(new InsnNode(Opcodes.POP));
            loadChunk.instructions.insert(head);
            modified = true;
        }

        MethodNode saveChunk = AsmUtils.findMethod(cn,
                "a", "func_75816_a", "saveChunk",
                "(Laab;Labw;)V",
                "(Lnet/minecraft/world/World;Lnet/minecraft/world/chunk/Chunk;)V");
        if (saveChunk != null) {
            InsnList head = new InsnList();
            head.add(new VarInsnNode(Opcodes.ALOAD, 1));
            head.add(new VarInsnNode(Opcodes.ALOAD, 2));
            head.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                    "com/hyperion/asm/patch/ChunkPatches",
                    "hookInvalidateCache",
                    "(Lnet/minecraft/world/World;Lnet/minecraft/world/chunk/Chunk;)V"));
            saveChunk.instructions.insert(head);
            modified = true;
        }

        return modified ? AsmUtils.writeClass(cn, true) : bytes;
    }

    private static byte[] patchChunkProviderServer(byte[] bytes) {
        ClassNode cn = AsmUtils.readClass(bytes);
        MethodNode loadChunk = AsmUtils.findMethod(cn,
                "c", "func_73158_c", "loadChunk",
                "(II)Labw;",
                "(II)Lnet/minecraft/world/chunk/Chunk;");
        if (loadChunk == null) {
            return bytes;
        }

        InsnList head = new InsnList();
        head.add(new VarInsnNode(Opcodes.ALOAD, 0));
        head.add(new VarInsnNode(Opcodes.ILOAD, 1));
        head.add(new VarInsnNode(Opcodes.ILOAD, 2));
        head.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                "com/hyperion/opt/chunk/ChunkPrefetcher",
                "onChunkLoad",
                "(Lnet/minecraft/world/gen/ChunkProviderServer;II)V"));
        loadChunk.instructions.insert(head);

        return AsmUtils.writeClass(cn, false);
    }

    private static byte[] patchPlayerManager(byte[] bytes) {
        ClassNode cn = AsmUtils.readClass(bytes);
        MethodNode update = AsmUtils.findMethod(cn,
                "b", "func_72693_b", "updatePlayerInstances", "()V", "()V");
        if (update == null) {
            return bytes;
        }

        InsnList head = new InsnList();
        head.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                "com/hyperion/opt/chunk/ChunkSendBudget",
                "beginTick", "()V"));
        update.instructions.insert(head);

        return AsmUtils.writeClass(cn, false);
    }

    public static Chunk hookTryAsyncLoad(AnvilChunkLoader loader, World world, int cx, int cz) {
        if (!HyperionConfig.enableAsyncChunkIO || loader == null || world == null || world.provider == null) {
            return null;
        }
        resolveAnvilReflection();
        if (checkedReadMethod == null) {
            return null;
        }

        if (isPendingSave(loader, cx, cz)) {
            return null;
        }

        NBTTagCompound tag = AsyncChunkIO.pollCachedNbt(world.provider.dimensionId, cx, cz);
        if (tag == null) {
            return null;
        }

        try {
            return (Chunk) checkedReadMethod.invoke(loader, world, Integer.valueOf(cx), Integer.valueOf(cz), tag);
        } catch (Throwable t) {
            return null;
        }
    }

    public static void hookInvalidateCache(World world, Chunk chunk) {
        if (world != null && world.provider != null && chunk != null) {
            AsyncChunkIO.invalidate(world.provider.dimensionId, chunk.xPosition, chunk.zPosition);
        }
    }

    @SuppressWarnings("rawtypes")
    private static boolean isPendingSave(AnvilChunkLoader loader, int cx, int cz) {
        if (pendingSetField == null) {
            return false;
        }
        try {
            Object lock = syncLockMarker instanceof Field ? ((Field) syncLockMarker).get(loader) : loader;
            synchronized (lock != null ? lock : loader) {
                Set pending = (Set) pendingSetField.get(loader);
                if (pending == null || pending.isEmpty()) {
                    return false;
                }
                return pending.contains(new net.minecraft.world.ChunkCoordIntPair(cx, cz));
            }
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void resolveAnvilReflection() {
        if (anvilReflectionDone) {
            return;
        }
        synchronized (ChunkPatches.class) {
            if (anvilReflectionDone) {
                return;
            }
            try {
                Field[] fields = AnvilChunkLoader.class.getDeclaredFields();
                for (int i = 0; i < fields.length; i++) {
                    Field f = fields[i];
                    if (Set.class.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        pendingSetField = f;
                    } else if (f.getType() == Object.class) {
                        f.setAccessible(true);
                        syncLockMarker = f;
                    }
                }
                Method[] methods = AnvilChunkLoader.class.getDeclaredMethods();
                for (int i = 0; i < methods.length; i++) {
                    Method m = methods[i];
                    Class<?>[] params = m.getParameterTypes();
                    if (params.length == 4
                            && params[0] == World.class
                            && params[1] == int.class
                            && params[2] == int.class
                            && params[3] == NBTTagCompound.class
                            && m.getReturnType() == Chunk.class) {
                        m.setAccessible(true);
                        checkedReadMethod = m;
                        break;
                    }
                }
            } catch (Throwable ignored) {
            }
            anvilReflectionDone = true;
        }
    }
}