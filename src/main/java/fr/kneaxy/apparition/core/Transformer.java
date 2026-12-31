package fr.kneaxy.apparition.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.apache.logging.log4j.LogManager;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Adds this at the start of WorldProvider.getRandomizedSpawnPoint, a method added by Forge:
 *
 * <pre>BlockPos ready = Apparition.point(this);
 * if (ready != null) return ready;</pre>
 *
 * And replaces manager.setConnectionState(PLAY) in NetworkDispatcher.serverInitiateHandshake, in Forge:
 *
 * <pre>Login.play(manager, PLAY, manager.channel());</pre>
 *
 * And adds this at the start of NetHandlerLoginServer.tryAcceptPlayer, called every tick for a player ready to join:
 *
 * <pre>if (!Login.turn(networkManager)) return;</pre>
 *
 * And this in NetHandlerPlayServer.processClientStatus, once it runs on the server thread:
 *
 * <pre>if (Respawn.hold(this, packet)) return;</pre>
 */
public final class Transformer implements IClassTransformer {
    private static final String POS = "net/minecraft/util/math/BlockPos";
    private static final String DISPATCHER = "net/minecraftforge/fml/common/network/handshake/NetworkDispatcher";
    private static final String CHANNEL = "io/netty/channel/Channel";
    private static final String STATE = "Lnet/minecraft/network/EnumConnectionState;";
    private static final String MANAGER = "Lnet/minecraft/network/NetworkManager;";

    /** True when this change is already there. */
    private static boolean done(MethodNode method, String owner) {
        for (org.objectweb.asm.tree.AbstractInsnNode code = method.instructions.getFirst(); code != null; code = code.getNext()) {
            if (code instanceof MethodInsnNode && ((MethodInsnNode) code).owner.equals(owner)) return true;
        }
        return false;
    }

    private static byte[] respawn(byte[] data) {
        ClassNode node = new ClassNode();
        new ClassReader(data).accept(node, 0);
        String packet = "Lnet/minecraft/network/play/client/CPacketClientStatus;";
        for (MethodNode method : node.methods) {
            if (!method.name.equals("func_147342_a") || !method.desc.equals("(" + packet + ")V")) continue;
            if (done(method, "fr/kneaxy/apparition/Respawn")) return data;
            for (org.objectweb.asm.tree.AbstractInsnNode found = method.instructions.getFirst(); found != null; found = found.getNext()) {
                // The game first moves the request to the server thread. A frame before that means another mod changed the start.
                if (found instanceof FrameNode) break;
                if (!(found instanceof MethodInsnNode) || !((MethodInsnNode) found).owner.equals("net/minecraft/network/PacketThreadUtil")) continue;
                LabelNode vanilla = new LabelNode(new Label());
                InsnList code = new InsnList();
                code.add(new VarInsnNode(Opcodes.ALOAD, 0));
                code.add(new VarInsnNode(Opcodes.ALOAD, 1));
                code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "fr/kneaxy/apparition/Respawn", "hold", "(L" + node.name + ";" + packet + ")Z", false));
                code.add(new JumpInsnNode(Opcodes.IFEQ, vanilla));
                code.add(new InsnNode(Opcodes.RETURN));
                code.add(vanilla);
                code.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
                method.instructions.insert(found, code);
                ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
                node.accept(writer);
                LogManager.getLogger("Instant Spawn Points").info("Respawn queue added");
                return writer.toByteArray();
            }
        }
        LogManager.getLogger("Instant Spawn Points").warn("Respawn queue not added: players who die together will not wait for a point");
        return data;
    }

    private static byte[] queue(byte[] data) {
        ClassNode node = new ClassNode();
        new ClassReader(data).accept(node, 0);
        boolean field = node.fields.stream().anyMatch(found -> found.name.equals("field_147333_a") && found.desc.equals(MANAGER));
        for (MethodNode method : node.methods) {
            if (!field || !method.name.equals("func_147326_c") || !method.desc.equals("()V")) continue;
            if (done(method, "fr/kneaxy/apparition/Login")) return data;
            LabelNode accept = new LabelNode(new Label());
            InsnList code = new InsnList();
            code.add(new VarInsnNode(Opcodes.ALOAD, 0));
            code.add(new FieldInsnNode(Opcodes.GETFIELD, node.name, "field_147333_a", MANAGER));
            code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "fr/kneaxy/apparition/Login", "turn", "(" + MANAGER + ")Z", false));
            code.add(new JumpInsnNode(Opcodes.IFNE, accept));
            code.add(new InsnNode(Opcodes.RETURN));
            code.add(accept);
            code.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
            method.instructions.insert(code);
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            node.accept(writer);
            LogManager.getLogger("Instant Spawn Points").info("Login queue added");
            return writer.toByteArray();
        }
        LogManager.getLogger("Instant Spawn Points").warn("Login queue not added: players can still join at the same instant");
        return data;
    }

    private static byte[] login(byte[] data) {
        ClassNode node = new ClassNode();
        new ClassReader(data).accept(node, 0);
        boolean field = node.fields.stream().anyMatch(found -> found.name.equals("manager") && found.desc.equals(MANAGER));
        for (MethodNode method : node.methods) {
            if (!field || !method.name.equals("serverInitiateHandshake") || !method.desc.equals("()I")) continue;
            if (done(method, "fr/kneaxy/apparition/Login")) return data;
            MethodInsnNode change = null;
            int changes = 0;
            for (org.objectweb.asm.tree.AbstractInsnNode code = method.instructions.getFirst(); code != null; code = code.getNext()) {
                if (!(code instanceof MethodInsnNode) || !((MethodInsnNode) code).desc.equals("(" + STATE + ")V")) continue;
                change = (MethodInsnNode) code;
                changes++;
            }
            // Changed by another mod: leave it alone.
            if (changes != 1 || !change.owner.equals("net/minecraft/network/NetworkManager")) break;
            InsnList code = new InsnList();
            code.add(new VarInsnNode(Opcodes.ALOAD, 0));
            code.add(new FieldInsnNode(Opcodes.GETFIELD, DISPATCHER, "manager", MANAGER));
            code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/network/NetworkManager", "channel", "()L" + CHANNEL + ";", false));
            code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "fr/kneaxy/apparition/Login", "play", "(" + MANAGER + STATE + "L" + CHANNEL + ";)V", false));
            method.instructions.insert(change, code);
            method.instructions.remove(change);
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            node.accept(writer);
            LogManager.getLogger("Instant Spawn Points").info("Login patched");
            return writer.toByteArray();
        }
        LogManager.getLogger("Instant Spawn Points").warn("Login not found: the Forge login bug is not fixed");
        return data;
    }

    @Override
    public byte[] transform(String name, String transformedName, byte[] data) {
        try {
            return change(transformedName, data);
        } catch (RuntimeException error) {
            // Changed by another mod in an unknown way: leave the class as it is.
            LogManager.getLogger("Instant Spawn Points").error("Could not change " + transformedName, error);
            return data;
        }
    }

    private static byte[] change(String transformedName, byte[] data) {
        if (data != null && DISPATCHER.replace('/', '.').equals(transformedName)) return login(data);
        if (data != null && "net.minecraft.server.network.NetHandlerLoginServer".equals(transformedName)) return queue(data);
        if (data != null && "net.minecraft.network.NetHandlerPlayServer".equals(transformedName)) return respawn(data);
        if (data == null || !"net.minecraft.world.WorldProvider".equals(transformedName)) return data;
        ClassNode node = new ClassNode();
        new ClassReader(data).accept(node, 0);
        for (MethodNode method : node.methods) {
            if (!method.name.equals("getRandomizedSpawnPoint") || !method.desc.equals("()L" + POS + ";")) continue;
            if (done(method, "fr/kneaxy/apparition/Apparition")) return data;
            LabelNode vanilla = new LabelNode(new Label());
            InsnList code = new InsnList();
            code.add(new VarInsnNode(Opcodes.ALOAD, 0));
            code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "fr/kneaxy/apparition/Apparition", "point",
                "(Lnet/minecraft/world/WorldProvider;)L" + POS + ";", false));
            code.add(new InsnNode(Opcodes.DUP));
            code.add(new JumpInsnNode(Opcodes.IFNULL, vanilla));
            code.add(new InsnNode(Opcodes.ARETURN));
            code.add(vanilla);
            code.add(new FrameNode(Opcodes.F_SAME1, 0, null, 1, new Object[] {POS}));
            code.add(new InsnNode(Opcodes.POP));
            method.instructions.insert(code);
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            node.accept(writer);
            LogManager.getLogger("Instant Spawn Points").info("Spawn search patched");
            return writer.toByteArray();
        }
        LogManager.getLogger("Instant Spawn Points").error("Spawn search not found: the mod will do nothing");
        return data;
    }
}