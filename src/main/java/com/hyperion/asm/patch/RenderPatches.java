package com.hyperion.asm.patch;

import java.util.List;
import com.hyperion.asm.ObfMappings;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

public final class RenderPatches {

    private RenderPatches() {
    }

    public static byte[] transform(String rawName, String transformedName, byte[] bytes) {
        if (ObfMappings.isClass(rawName, transformedName, "bfy", "net.minecraft.client.renderer.RenderGlobal")) {
            return patchRenderGlobal(bytes);
        }
        if (ObfMappings.isClass(rawName, transformedName, null, "net.minecraft.client.renderer.EntityRenderer")) {
            return patchEntityRenderer(bytes);
        }
        if (ObfMappings.isClass(rawName, transformedName, "beu", "net.minecraft.client.particle.EffectRenderer")) {
            return patchEffectRenderer(bytes);
        }
        if (ObfMappings.isClass(rawName, transformedName, null, "net.minecraft.client.Minecraft")) {
            return patchMinecraft(bytes);
        }
        if (ObfMappings.isClass(rawName, transformedName, "bir", "net.minecraft.client.renderer.texture.TextureMap")) {
            return patchTextureMap(bytes);
        }
        if (ObfMappings.isClass(rawName, transformedName, "bil", "net.minecraft.client.renderer.texture.TextureStitched")) {
            return patchTextureStitched(bytes);
        }
        if (ObfMappings.isClass(rawName, transformedName, "ayb", "net.minecraft.client.gui.GuiVideoSettings")) {
            return patchGuiScreen(bytes, "hookVideoGuiInit", "hookVideoGuiAction");
        }
        if (ObfMappings.isClass(rawName, transformedName, null, "net.minecraft.client.gui.GuiIngameMenu")) {
            return patchGuiScreen(bytes, "hookIngameMenuInit", "hookIngameMenuAction");
        }
        if (ObfMappings.isClass(rawName, transformedName, null, "net.minecraft.client.renderer.ItemRenderer")) {
            return patchItemRenderer(bytes);
        }
        if (ObfMappings.isClass(rawName, transformedName, null, "net.minecraft.client.renderer.entity.RenderManager")) {
            return patchRenderManager(bytes);
        }
        if (ObfMappings.isClass(rawName, transformedName, null, "net.minecraft.client.renderer.entity.Render")) {
            return patchRender(bytes);
        }
        if (ObfMappings.isClass(rawName, transformedName, null, "net.minecraft.client.renderer.tileentity.TileEntityRenderer")) {
            return patchTileEntityRenderer(bytes);
        }
        return bytes;
    }

    @SuppressWarnings("unchecked")
    private static byte[] patchEntityRenderer(byte[] bytes) {
        ClassNode cn = AsmUtils.readClass(bytes);
        boolean modified = false;
        List<MethodNode> methods = (List<MethodNode>) cn.methods;
        for (int i = 0, n = methods.size(); i < n; i++) {
            MethodNode mn = methods.get(i);
            if ("(FJ)V".equals(mn.desc) || ObfMappings.matchMethodName(mn.name, null, "func_78471_a", "renderWorld")) {
                mn.instructions.insert(new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "com/hyperion/asm/patch/RenderHooks", "hookRenderWorldHead", "()V"));

                AbstractInsnNode insn = mn.instructions.getFirst();
                while (insn != null) {
                    AbstractInsnNode next = insn.getNext();
                    if (insn.getOpcode() == Opcodes.SIPUSH && ((IntInsnNode) insn).operand == 256
                            && next instanceof MethodInsnNode) {
                        MethodInsnNode m = (MethodInsnNode) next;
                        if ("org/lwjgl/opengl/GL11".equals(m.owner) && "glClear".equals(m.name)) {
                            InsnList pre = new InsnList();
                            pre.add(new VarInsnNode(Opcodes.FLOAD, 1));
                            pre.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                                    "com/hyperion/asm/patch/RenderHooks", "hookRenderWorldComposite", "(F)V"));
                            mn.instructions.insertBefore(insn, pre);
                        }
                    } else if (insn.getOpcode() == Opcodes.RETURN) {
                        InsnList tail = new InsnList();
                        tail.add(new VarInsnNode(Opcodes.FLOAD, 1));
                        tail.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                                "com/hyperion/asm/patch/RenderHooks", "hookRenderWorldTail", "(F)V"));
                        mn.instructions.insertBefore(insn, tail);
                    }
                    insn = next;
                }
                modified = true;
            } else if (ObfMappings.matchMethod(mn, "d", "func_78474_d", "renderRainSnow", "(F)V", "(F)V")) {
                // Chuva/neve sem escrita de profundidade quando o ceu do Photon esta ativo.
                AbstractInsnNode insn = mn.instructions.getFirst();
                while (insn != null) {
                    AbstractInsnNode next = insn.getNext();
                    if (insn.getOpcode() == Opcodes.RETURN) {
                        mn.instructions.insertBefore(insn, new MethodInsnNode(Opcodes.INVOKESTATIC,
                                "com/hyperion/asm/patch/RenderHooks", "hookRainEnd", "()V"));
                    }
                    insn = next;
                }
                mn.instructions.insert(new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "com/hyperion/asm/patch/RenderHooks", "hookRainBegin", "()V"));
                modified = true;
            }
        }
        return modified ? AsmUtils.writeClass(cn, true) : bytes;
    }

    @SuppressWarnings("unchecked")
    private static byte[] patchRenderGlobal(byte[] bytes) {
        ClassNode cn = AsmUtils.readClass(bytes);
        boolean modified = false;

        List<MethodNode> methods = (List<MethodNode>) cn.methods;
        for (int i = 0, n = methods.size(); i < n; i++) {
            MethodNode mn = methods.get(i);
            if (ObfMappings.matchMethod(mn, "a", "func_72719_a", "sortAndRender",
                    "(Lng;ID)I", "(Lnet/minecraft/entity/EntityLiving;ID)I")) {
                InsnList head = new InsnList();
                LabelNode vanillaLabel = new LabelNode();
                head.add(new VarInsnNode(Opcodes.ALOAD, 1));
                head.add(new VarInsnNode(Opcodes.ILOAD, 2));
                head.add(new VarInsnNode(Opcodes.DLOAD, 3));
                head.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "com/hyperion/asm/patch/RenderHooks", "hookSortAndRender",
                        "(Lnet/minecraft/entity/EntityLiving;ID)I"));
                head.add(new InsnNode(Opcodes.DUP));
                head.add(new JumpInsnNode(Opcodes.IFLT, vanillaLabel));
                head.add(new InsnNode(Opcodes.IRETURN));
                head.add(vanillaLabel);
                head.add(new InsnNode(Opcodes.POP));
                mn.instructions.insert(head);
                modified = true;
            } else if ("(Lng;Z)Z".equals(mn.desc) || "(Lnet/minecraft/entity/EntityLiving;Z)Z".equals(mn.desc)
                    || ObfMappings.matchMethod(mn, "a", "func_72716_a", "updateRenderers",
                            "(Lng;Z)Z", "(Lnet/minecraft/entity/EntityLiving;Z)Z")) {
                InsnList head = new InsnList();
                LabelNode vanillaLabel = new LabelNode();
                head.add(new VarInsnNode(Opcodes.ALOAD, 0));
                head.add(new VarInsnNode(Opcodes.ALOAD, 1));
                head.add(new VarInsnNode(Opcodes.ILOAD, 2));
                head.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "com/hyperion/asm/patch/RenderHooks", "hookUpdateRenderers",
                        "(Lnet/minecraft/client/renderer/RenderGlobal;Lnet/minecraft/entity/EntityLiving;Z)Z"));
                head.add(new JumpInsnNode(Opcodes.IFEQ, vanillaLabel));
                head.add(new InsnNode(Opcodes.ICONST_1));
                head.add(new InsnNode(Opcodes.IRETURN));
                head.add(vanillaLabel);
                mn.instructions.insert(head);
                RenderHooks.asmUpdateRenderersPatched = true;
                modified = true;
            } else if (ObfMappings.matchMethod(mn, "a", "func_72733_a", "renderAllRenderers", "(ID)V", "(ID)V")) {
                InsnList head = new InsnList();
                LabelNode vanillaLabel = new LabelNode();
                head.add(new VarInsnNode(Opcodes.ILOAD, 1));
                head.add(new VarInsnNode(Opcodes.DLOAD, 2));
                head.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "com/hyperion/asm/patch/RenderHooks", "hookRenderAllRenderers", "(ID)Z"));
                head.add(new JumpInsnNode(Opcodes.IFEQ, vanillaLabel));
                head.add(new InsnNode(Opcodes.RETURN));
                head.add(vanillaLabel);
                mn.instructions.insert(head);
                modified = true;
            } else if (ObfMappings.matchMethod(mn, "b", "func_72718_b", "renderClouds", "(F)V", "(F)V")) {
                InsnList head = new InsnList();
                LabelNode cont = new LabelNode();
                head.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "com/hyperion/asm/patch/RenderHooks", "hookShouldHideVanillaClouds", "()Z"));
                head.add(new JumpInsnNode(Opcodes.IFEQ, cont));
                head.add(new InsnNode(Opcodes.RETURN));
                head.add(cont);
                mn.instructions.insert(head);
                modified = true;
            } else if (ObfMappings.matchMethod(mn, "b", "func_72725_b", "markBlocksForUpdate", "(IIIIII)V", "(IIIIII)V")) {
                InsnList head = new InsnList();
                head.add(new VarInsnNode(Opcodes.ILOAD, 1));
                head.add(new VarInsnNode(Opcodes.ILOAD, 2));
                head.add(new VarInsnNode(Opcodes.ILOAD, 3));
                head.add(new VarInsnNode(Opcodes.ILOAD, 4));
                head.add(new VarInsnNode(Opcodes.ILOAD, 5));
                head.add(new VarInsnNode(Opcodes.ILOAD, 6));
                head.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "com/hyperion/render/gl/TerrainRenderer", "markBlocksDirty", "(IIIIII)V"));
                mn.instructions.insert(head);
                modified = true;
            } else if (ObfMappings.matchMethod(mn, "a", "func_72714_a", "renderSky", "(F)V", "(F)V")) {
                InsnList head = new InsnList();
                LabelNode cont = new LabelNode();
                head.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "com/hyperion/asm/patch/RenderHooks", "hookShouldSkipVanillaSky", "()Z"));
                head.add(new JumpInsnNode(Opcodes.IFEQ, cont));
                head.add(new InsnNode(Opcodes.RETURN));
                head.add(cont);
                mn.instructions.insert(head);
                modified = true;
            } else if (ObfMappings.matchMethod(mn, "a", "func_72712_a", "loadRenderers", "()V", "()V")) {
                mn.instructions.insert(new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "com/hyperion/asm/patch/RenderHooks", "hookResetRenderers", "()V"));
                modified = true;
            }
        }
        return modified ? AsmUtils.writeClass(cn, true) : bytes;
    }

    // Overlay de agua vanilla: sem ele a profundidade da mao volta a marcar so a mao (a nevoa e do shader).
    @SuppressWarnings("unchecked")
    private static byte[] patchItemRenderer(byte[] bytes) {
        ClassNode cn = AsmUtils.readClass(bytes);
        boolean modified = false;
        List<MethodNode> methods = (List<MethodNode>) cn.methods;
        for (int i = 0, n = methods.size(); i < n; i++) {
            MethodNode mn = methods.get(i);
            if ("(F)V".equals(mn.desc)
                    && (ObfMappings.matchMethodName(mn.name, null, "func_78448_c", "renderWarpedTextureOverlay")
                        || hasLdc(mn, "/misc/water.png"))) {
                System.out.println("[Hyperion] Overlay de agua vanilla desativado em ItemRenderer." + mn.name);
                InsnList head = new InsnList();
                LabelNode cont = new LabelNode();
                head.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "com/hyperion/asm/patch/RenderHooks", "hookSkipWaterOverlay", "()Z"));
                head.add(new JumpInsnNode(Opcodes.IFEQ, cont));
                head.add(new InsnNode(Opcodes.RETURN));
                head.add(cont);
                mn.instructions.insert(head);
                modified = true;
                break;
            }
        }
        if (!modified) System.out.println("[Hyperion] AVISO: overlay de agua vanilla nao encontrado no ItemRenderer.");
        return modified ? AsmUtils.writeClass(cn, true) : bytes;
    }

    /** Nome do metodo independente: notch, SRG ou MCP, o metodo do overlay e o unico (F)V com essa textura. */
    private static boolean hasLdc(MethodNode mn, String value) {
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof LdcInsnNode && value.equals(((LdcInsnNode) insn).cst)) return true;
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private static byte[] patchRenderManager(byte[] bytes) {
        ClassNode cn = AsmUtils.readClass(bytes);
        boolean modified = false;
        List<MethodNode> methods = (List<MethodNode>) cn.methods;
        for (int i = 0, n = methods.size(); i < n; i++) {
            MethodNode mn = methods.get(i);
            if ("(Lmp;F)V".equals(mn.desc) || "(Lnet/minecraft/entity/Entity;F)V".equals(mn.desc)
                    || ObfMappings.matchMethodName(mn.name, null, "func_78720_a", "renderEntity")) {
                InsnList head = new InsnList();
                LabelNode cont = new LabelNode();
                head.add(new VarInsnNode(Opcodes.ALOAD, 1));
                head.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "com/hyperion/asm/patch/RenderHooks", "hookShouldSkipEntity", "(Lnet/minecraft/entity/Entity;)Z"));
                head.add(new JumpInsnNode(Opcodes.IFEQ, cont));
                head.add(new InsnNode(Opcodes.RETURN));
                head.add(cont);
                mn.instructions.insert(head);
                modified = true;
                break;
            }
        }
        return modified ? AsmUtils.writeClass(cn, true) : bytes;
    }

    /** renderShadow (sombra redonda vanilla): o metodo (Entity,DDDFF)V que carrega shadow.png (o acesso pode vir alterado). */
    @SuppressWarnings("unchecked")
    private static byte[] patchRender(byte[] bytes) {
        ClassNode cn = AsmUtils.readClass(bytes);
        boolean modified = false;
        for (MethodNode mn : (List<MethodNode>) cn.methods) {
            if (!"(Lmp;DDDFF)V".equals(mn.desc) && !"(Lnet/minecraft/entity/Entity;DDDFF)V".equals(mn.desc)) continue;
            if (!hasLdc(mn, "%clamp%/misc/shadow.png")) continue;
            InsnList head = new InsnList();
            LabelNode cont = new LabelNode();
            head.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                    "com/hyperion/asm/patch/RenderHooks", "hookSkipVanillaShadow", "()Z"));
            head.add(new JumpInsnNode(Opcodes.IFEQ, cont));
            head.add(new InsnNode(Opcodes.RETURN));
            head.add(cont);
            mn.instructions.insert(head);
            modified = true;
            break;
        }
        if (!modified) System.out.println("[Hyperion] AVISO: renderShadow nao encontrado em Render.");
        return modified ? AsmUtils.writeClass(cn, true) : bytes;
    }

    @SuppressWarnings("unchecked")
    private static byte[] patchTileEntityRenderer(byte[] bytes) {
        ClassNode cn = AsmUtils.readClass(bytes);
        boolean modified = false;
        List<MethodNode> methods = (List<MethodNode>) cn.methods;
        for (int i = 0, n = methods.size(); i < n; i++) {
            MethodNode mn = methods.get(i);
            if ("(Lnet/minecraft/tileentity/TileEntity;F)V".equals(mn.desc)
                    || ObfMappings.matchMethodName(mn.name, null, "func_76950_a", "renderTileEntity")) {
                InsnList head = new InsnList();
                LabelNode cont = new LabelNode();
                head.add(new VarInsnNode(Opcodes.ALOAD, 1));
                head.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                        "com/hyperion/asm/patch/RenderHooks", "hookShouldSkipTileEntity", "(Lnet/minecraft/tileentity/TileEntity;)Z"));
                head.add(new JumpInsnNode(Opcodes.IFEQ, cont));
                head.add(new InsnNode(Opcodes.RETURN));
                head.add(cont);
                mn.instructions.insert(head);
                modified = true;
                break;
            }
        }
        return modified ? AsmUtils.writeClass(cn, true) : bytes;
    }

    /** renderParticles/renderLitParticles: EntityFX.renderParticle -> ParticleCuller.render (mesma pilha). */
    @SuppressWarnings("unchecked")
    private static byte[] patchEffectRenderer(byte[] bytes) {
        ClassNode cn = AsmUtils.readClass(bytes);
        boolean modified = false;
        List<MethodNode> methods = (List<MethodNode>) cn.methods;
        for (int i = 0, n = methods.size(); i < n; i++) {
            MethodNode mn = methods.get(i);
            boolean target = ObfMappings.matchMethod(mn, "a", "func_78874_a", "renderParticles",
                    "(Lmp;F)V", "(Lnet/minecraft/entity/Entity;F)V")
                    || ObfMappings.matchMethod(mn, "b", "func_78872_b", "renderLitParticles",
                    "(Lmp;F)V", "(Lnet/minecraft/entity/Entity;F)V");
            if (!target) continue;
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn.getOpcode() != Opcodes.INVOKEVIRTUAL) continue;
                MethodInsnNode m = (MethodInsnNode) insn;
                boolean owner = "bet".equals(m.owner) || "net/minecraft/client/particle/EntityFX".equals(m.owner);
                boolean desc = "(Lbgd;FFFFFF)V".equals(m.desc)
                        || "(Lnet/minecraft/client/renderer/Tessellator;FFFFFF)V".equals(m.desc);
                if (!owner || !desc || !ObfMappings.matchMethodName(m.name, "a", "func_70539_a", "renderParticle")) continue;
                MethodInsnNode repl = new MethodInsnNode(Opcodes.INVOKESTATIC, "com/hyperion/render/gl/ParticleCuller",
                        "render", "(Lnet/minecraft/client/particle/EntityFX;Lnet/minecraft/client/renderer/Tessellator;FFFFFF)V");
                mn.instructions.set(m, repl);
                insn = repl;
                modified = true;
            }
        }
        return modified ? AsmUtils.writeClass(cn, false) : bytes;
    }

    /** checkGLError: glGetError por frame e um sync com o driver; so roda com debug.glErrors. */
    @SuppressWarnings("unchecked")
    private static byte[] patchMinecraft(byte[] bytes) {
        ClassNode cn = AsmUtils.readClass(bytes);
        boolean modified = false;
        List<MethodNode> methods = (List<MethodNode>) cn.methods;
        for (int i = 0, n = methods.size(); i < n; i++) {
            MethodNode mn = methods.get(i);
            if ((mn.access & Opcodes.ACC_STATIC) != 0 || !"(Ljava/lang/String;)V".equals(mn.desc)) continue;
            if (!callsGlGetError(mn)) continue;
            AsmUtils.injectVoidHeadCancel(mn, "com/hyperion/asm/patch/RenderHooks",
                    "hookSkipGlErrorCheck", "(Ljava/lang/Object;)Z");
            modified = true;
            break;
        }
        return modified ? AsmUtils.writeClass(cn, true) : bytes;
    }

    private static boolean callsGlGetError(MethodNode mn) {
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn.getOpcode() == Opcodes.INVOKESTATIC) {
                MethodInsnNode m = (MethodInsnNode) insn;
                if ("org/lwjgl/opengl/GL11".equals(m.owner) && "glGetError".equals(m.name)) return true;
            }
        }
        return false;
    }

    private static byte[] patchTextureMap(byte[] bytes) {
        ClassNode cn = AsmUtils.readClass(bytes);
        MethodNode updateAnims = AsmUtils.findMethod(cn, "c", "func_94248_c", "updateAnimations", "()V", "()V");
        if (updateAnims == null) return bytes;
        InsnList head = new InsnList();
        head.add(new VarInsnNode(Opcodes.ALOAD, 0));
        head.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "com/hyperion/asm/patch/RenderHooks", "hookBeginAtlasUpdate", "(Ljava/lang/Object;)V"));
        updateAnims.instructions.insert(head);
        AbstractInsnNode insn = updateAnims.instructions.getFirst();
        while (insn != null) {
            AbstractInsnNode next = insn.getNext();
            if (insn.getOpcode() == Opcodes.RETURN) {
                updateAnims.instructions.insertBefore(insn,
                        new MethodInsnNode(Opcodes.INVOKESTATIC, "com/hyperion/asm/patch/RenderHooks", "hookEndAtlasUpdate", "()V"));
            }
            insn = next;
        }
        return AsmUtils.writeClass(cn, false);
    }

    private static byte[] patchTextureStitched(byte[] bytes) {
        ClassNode cn = AsmUtils.readClass(bytes);
        MethodNode updateAnim = AsmUtils.findMethod(cn, "l", "func_94219_l", "updateAnimation", "()V", "()V");
        if (updateAnim == null) return bytes;
        AsmUtils.injectVoidHeadCancel(updateAnim, "com/hyperion/asm/patch/RenderHooks", "hookShouldSkipSprite", "(Ljava/lang/Object;)Z");
        return AsmUtils.writeClass(cn, true);
    }

    @SuppressWarnings("unchecked")
    private static byte[] patchGuiScreen(byte[] bytes, String initHook, String actionHook) {
        ClassNode cn = AsmUtils.readClass(bytes);
        boolean modified = false;
        List<MethodNode> methods = (List<MethodNode>) cn.methods;
        for (int i = 0, n = methods.size(); i < n; i++) {
            MethodNode mn = methods.get(i);
            if (ObfMappings.matchMethod(mn, "A_", "func_73866_w_", "initGui", "()V", "()V")) {
                AbstractInsnNode insn = mn.instructions.getFirst();
                while (insn != null) {
                    AbstractInsnNode next = insn.getNext();
                    if (insn.getOpcode() == Opcodes.RETURN) {
                        InsnList addBtn = new InsnList();
                        addBtn.add(new VarInsnNode(Opcodes.ALOAD, 0));
                        addBtn.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "com/hyperion/asm/patch/RenderHooks", initHook, "(Lnet/minecraft/client/gui/GuiScreen;)V"));
                        mn.instructions.insertBefore(insn, addBtn);
                        modified = true;
                    }
                    insn = next;
                }
            } else if (ObfMappings.matchMethod(mn, "a", "func_73875_a", "actionPerformed", "(Lawg;)V", "(Lnet/minecraft/client/gui/GuiButton;)V")) {
                InsnList head = new InsnList();
                LabelNode cont = new LabelNode();
                head.add(new VarInsnNode(Opcodes.ALOAD, 0));
                head.add(new VarInsnNode(Opcodes.ALOAD, 1));
                head.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "com/hyperion/asm/patch/RenderHooks", actionHook, "(Lnet/minecraft/client/gui/GuiScreen;Lnet/minecraft/client/gui/GuiButton;)Z"));
                head.add(new JumpInsnNode(Opcodes.IFEQ, cont));
                head.add(new InsnNode(Opcodes.RETURN));
                head.add(cont);
                mn.instructions.insert(head);
                modified = true;
            }
        }
        return modified ? AsmUtils.writeClass(cn, true) : bytes;
    }
}