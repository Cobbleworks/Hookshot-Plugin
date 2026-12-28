package com.hookshot.harness;

import org.bukkit.Location;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;

/** Packet access of Paper 26.2 and 26.3 for client-only displays and passenger lists. */
final class HarnessDisplayPackets {

    private static final String GAME_PACKET = "net.minecraft.network.protocol.game.Clientbound";

    private final Field connection;
    /** Holds the arm swing since 26.3; null before, when the player itself did. */
    private final Field swingState;
    private final Field swingProgress;
    private final Method sendPacket;
    private final Method handle;
    private final Method entityType;
    private final Method entityData;
    private final Method nonDefaultValues;
    private final Method packDirty;
    private final Object zeroVelocity;
    private final Constructor<?> spawnPacket;
    private final Constructor<?> dataPacket;
    private final Constructor<?> mountPacket;
    private final Constructor<?> removePacket;
    private final Constructor<?> bundlePacket;
    private final Constructor<?> friendlyBuffer;
    private final Method newBuffer;
    private final Method writeVarInt;
    private final Method writeVarIntArray;
    private final Method releaseBuffer;

    HarnessDisplayPackets() throws ReflectiveOperationException {
        Class<?> craftEntity = Class.forName("org.bukkit.craftbukkit.entity.CraftEntity");
        Class<?> serverPlayer = Class.forName("net.minecraft.server.level.ServerPlayer");
        Class<?> packet = Class.forName("net.minecraft.network.protocol.Packet");
        Class<?> vec3 = Class.forName("net.minecraft.world.phys.Vec3");
        Class<?> byteBuf = Class.forName("io.netty.buffer.ByteBuf");
        Class<?> friendlyByteBuf = Class.forName("net.minecraft.network.FriendlyByteBuf");
        handle = craftEntity.getMethod("getHandle");
        entityType = handle.getReturnType().getMethod("getType");
        entityData = handle.getReturnType().getMethod("getEntityData");
        nonDefaultValues = entityData.getReturnType().getMethod("getNonDefaultValues");
        packDirty = entityData.getReturnType().getMethod("packDirty");
        connection = serverPlayer.getField("connection");
        // The same value the game turns the body by. The public isSwinging() of 26.3 differs from it whenever a swing starts.
        swingState = swingState();
        swingProgress = swingState == null ? serverPlayer.getField("attackAnim")
                : accessible(swingState.getType().getDeclaredField("animation"));
        sendPacket = connection.getType().getMethod("send", packet);
        zeroVelocity = vec3.getField("ZERO").get(null);

        spawnPacket = Class.forName(GAME_PACKET + "AddEntityPacket").getConstructor(int.class, UUID.class,
                double.class, double.class, double.class, float.class, float.class, entityType.getReturnType(),
                int.class, vec3, double.class);
        dataPacket = Class.forName(GAME_PACKET + "SetEntityDataPacket").getConstructor(int.class, List.class);
        mountPacket = Class.forName(GAME_PACKET + "SetPassengersPacket").getDeclaredConstructor(friendlyByteBuf);
        mountPacket.setAccessible(true);
        removePacket = Class.forName(GAME_PACKET + "RemoveEntitiesPacket").getConstructor(int[].class);
        bundlePacket = Class.forName(GAME_PACKET + "BundlePacket").getConstructor(Iterable.class);

        friendlyBuffer = friendlyByteBuf.getConstructor(byteBuf);
        newBuffer = Class.forName("io.netty.buffer.Unpooled").getMethod("buffer");
        writeVarInt = friendlyByteBuf.getMethod("writeVarInt", int.class);
        writeVarIntArray = friendlyByteBuf.getMethod("writeVarIntArray", int[].class);
        releaseBuffer = byteBuf.getMethod("release");
    }

    private static Field swingState() throws ClassNotFoundException {
        try {
            return accessible(Class.forName("net.minecraft.world.entity.LivingEntity").getDeclaredField("swingState"));
        } catch (NoSuchFieldException olderVersion) {
            return null;
        }
    }

    private static Field accessible(Field field) {
        field.setAccessible(true);
        return field;
    }

    Object spawn(BlockDisplay display, Location at) throws ReflectiveOperationException {
        Object type = entityType.invoke(handle.invoke(display));
        return spawnPacket.newInstance(display.getEntityId(), display.getUniqueId(), at.getX(), at.getY(), at.getZ(),
                0f, 0f, type, 0, zeroVelocity, 0d);
    }

    Object data(BlockDisplay display, boolean full) throws ReflectiveOperationException {
        Object data = entityData.invoke(handle.invoke(display));
        Object values = (full ? nonDefaultValues : packDirty).invoke(data);
        return values == null ? null : dataPacket.newInstance(display.getEntityId(), values);
    }

    Object mount(int wearerId, int[] passengerIds) throws ReflectiveOperationException {
        // Decode from the vanilla packet's two fields without changing the server's passenger list.
        Object buffer = newBuffer.invoke(null);
        try {
            Object wrapper = friendlyBuffer.newInstance(buffer);
            writeVarInt.invoke(wrapper, wearerId);
            writeVarIntArray.invoke(wrapper, passengerIds);
            return mountPacket.newInstance(wrapper);
        } finally {
            releaseBuffer.invoke(buffer);
        }
    }

    Object remove(int[] displayIds) throws ReflectiveOperationException {
        return removePacket.newInstance(displayIds);
    }

    Object bundle(List<Object> packets) throws ReflectiveOperationException {
        return bundlePacket.newInstance(packets);
    }

    boolean isSwinging(Player player) throws ReflectiveOperationException {
        Object swinger = handle.invoke(player);
        if (swingState != null) {
            swinger = swingState.get(swinger);
        }
        return swingProgress.getFloat(swinger) > 0f;
    }

    void send(Player player, Object packet) throws ReflectiveOperationException {
        Object listener = connection.get(handle.invoke(player));
        if (listener != null) {
            sendPacket.invoke(listener, packet);
        }
    }
}
