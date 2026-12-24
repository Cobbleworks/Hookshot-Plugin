package com.hookshot.harness;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import com.hookshot.config.HookshotSettings;
import io.papermc.paper.event.player.PlayerUntrackEntityEvent;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/** Renders equipped canisters as passengers in each viewer's client. */
public final class HarnessRenderer implements Listener {

    private static final List<CanisterPart> CANISTER = List.of(
            new CanisterPart(Material.IRON_BLOCK, 0f, 0.19f, 0.46f, 0.28f),
            new CanisterPart(Material.POLISHED_DEEPSLATE, 0.22f, 0.21f, 0.07f, 0.30f),
            new CanisterPart(Material.POLISHED_DEEPSLATE, -0.22f, 0.21f, 0.07f, 0.30f));

    private final Plugin plugin;
    private final HarnessItem harness;
    private final HarnessDisplayPackets packets;
    private final Map<UUID, Canisters> equipped = new HashMap<>();
    private boolean showOwnCanisters;
    private boolean failed;

    private HarnessRenderer(Plugin plugin, HarnessItem harness, HarnessDisplayPackets packets,
                            HookshotSettings settings) {
        this.plugin = plugin;
        this.harness = harness;
        this.packets = packets;
        applySettings(settings);
    }

    public static HarnessRenderer register(Plugin plugin, HarnessItem harness, HookshotSettings settings) {
        try {
            HarnessRenderer renderer = new HarnessRenderer(plugin, harness, new HarnessDisplayPackets(), settings);
            plugin.getServer().getPluginManager().registerEvents(renderer, plugin);
            return renderer;
        } catch (ReflectiveOperationException | LinkageError exception) {
            plugin.getLogger().log(Level.WARNING, "This Paper build does not support the harness canister packets.", exception);
            return null;
        }
    }

    /** Applies on the next tick, when each wearer's viewers are refreshed. */
    public void applySettings(HookshotSettings settings) {
        showOwnCanisters = settings.showOwnCanisters();
    }

    @EventHandler
    public void onTickEnd(ServerTickEndEvent event) {
        if (failed) {
            return;
        }
        try {
            for (Player player : plugin.getServer().getOnlinePlayers()) {
                if (harness.isWearing(player) && !player.isDead() && !player.isInvisible()
                        && player.getGameMode() != GameMode.SPECTATOR
                        && player.getPose() != Pose.SLEEPING && player.getPose() != Pose.SPIN_ATTACK) {
                    equipped.computeIfAbsent(player.getUniqueId(), id -> new Canisters()).update(player);
                } else {
                    remove(player);
                }
            }
        } catch (ReflectiveOperationException | LinkageError exception) {
            failed = true;
            plugin.getLogger().log(Level.WARNING, "Harness canister rendering stopped after a packet error.", exception);
            clear();
        }
    }

    @EventHandler
    public void onUntrack(PlayerUntrackEntityEvent event) {
        Canisters canisters = equipped.get(event.getEntity().getUniqueId());
        if (canisters != null) {
            canisters.hideFrom(event.getPlayer());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        reset(event.getPlayer());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        reset(event.getPlayer());
    }

    @EventHandler
    public void onChangedWorld(PlayerChangedWorldEvent event) {
        reset(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        Canisters canisters = equipped.get(event.getPlayer().getUniqueId());
        if (canisters != null && event.hasChangedPosition()) {
            canisters.lastFeet = null;
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        remove(event.getEntity());
    }

    public void clear() {
        equipped.values().forEach(Canisters::hide);
        equipped.clear();
    }

    private void reset(Player player) {
        remove(player);
        equipped.values().forEach(canisters -> canisters.hideFrom(player));
    }

    private void remove(Player player) {
        Canisters canisters = equipped.remove(player.getUniqueId());
        if (canisters != null) {
            canisters.hide();
        }
    }

    private final class Canisters {
        private final List<BlockDisplay> displays = new ArrayList<>(2 * CANISTER.size());
        private final Set<Player> viewers = new HashSet<>();
        private Location lastFeet;
        private CanisterPose lastPose;
        private int[] lastPassengers = new int[0];
        private int[] displayIds;
        private Object removePacket;

        private void update(Player wearer) throws ReflectiveOperationException {
            Location feet = wearer.getLocation();
            double dx = lastFeet == null ? 0 : feet.getX() - lastFeet.getX();
            double dz = lastFeet == null ? 0 : feet.getZ() - lastFeet.getZ();
            float previousYaw = lastPose == null ? wearer.getBodyYaw() : lastPose.yaw();
            float yaw = nextBodyYaw(previousYaw, feet.getYaw(), dx, dz, wearer.isBlocking(), packets.isSwinging(wearer));
            CanisterPose pose = CanisterPose.of(wearer, feet, yaw);
            lastFeet = feet;
            Location seat = feet.clone().add(0, pose.seatHeight(), 0);
            List<Object> changes = updateParts(seat, pose);
            int[] passengers = wearer.getPassengers().stream().mapToInt(Entity::getEntityId).toArray();

            Set<Player> tracking = new HashSet<>(wearer.getTrackedBy());
            tracking.removeIf(viewer -> !viewer.canSee(wearer));
            if (showOwnCanisters) {
                tracking.add(wearer);
            } else {
                tracking.remove(wearer);
            }
            viewers.removeIf(viewer -> {
                if (tracking.contains(viewer)) {
                    return false;
                }
                sendRemoval(viewer);
                return true;
            });

            boolean passengersChanged = !Arrays.equals(lastPassengers, passengers);
            boolean hasNewViewer = !viewers.containsAll(tracking);
            Object mount = passengersChanged || hasNewViewer ? mountPacket(wearer, passengers) : null;
            Object updates = null;
            if (passengersChanged) {
                changes.add(mount);
            }
            if (!changes.isEmpty()) {
                updates = packets.bundle(changes);
            }
            Object spawn = hasNewViewer ? spawnPacket(seat, mount) : null;
            for (Player viewer : tracking) {
                if (viewers.add(viewer)) {
                    packets.send(viewer, spawn);
                } else if (updates != null) {
                    packets.send(viewer, updates);
                }
            }
            lastPassengers = passengers;
        }

        private List<Object> updateParts(Location seat, CanisterPose pose) throws ReflectiveOperationException {
            List<Object> changes = new ArrayList<>(2 * CANISTER.size() + 1);
            if (pose.equals(lastPose)) {
                return changes;
            }
            boolean creating = displays.isEmpty();
            int index = 0;
            for (int side = -1; side <= 1; side += 2) {
                Quaternionf tilt = new Quaternionf().rotationX(radians(12f)).rotateZ(radians(side * 8f));
                for (CanisterPart part : CANISTER) {
                    BlockDisplay display;
                    if (creating) {
                        display = seat.getWorld().createEntity(seat, BlockDisplay.class);
                        display.setBlock(part.material().createBlockData());
                        displays.add(display);
                    } else {
                        display = displays.get(index);
                    }
                    display.setTransformation(part.transformation(side, tilt, pose));
                    Object data = packets.data(display, false);
                    if (!creating && data != null) {
                        changes.add(data);
                    }
                    index++;
                }
            }
            if (creating) {
                displayIds = displays.stream().mapToInt(Entity::getEntityId).toArray();
                removePacket = packets.remove(displayIds);
            }
            lastPose = pose;
            return changes;
        }

        private Object mountPacket(Player wearer, int[] passengers) throws ReflectiveOperationException {
            // Preserve actual riders in the client list. The extra IDs exist only on the client.
            int[] clientPassengers = Arrays.copyOf(passengers, passengers.length + displayIds.length);
            System.arraycopy(displayIds, 0, clientPassengers, passengers.length, displayIds.length);
            return packets.mount(wearer.getEntityId(), clientPassengers);
        }

        private Object spawnPacket(Location seat, Object mount) throws ReflectiveOperationException {
            List<Object> spawn = new ArrayList<>(2 * displays.size() + 1);
            for (BlockDisplay display : displays) {
                spawn.add(packets.spawn(display, seat));
                spawn.add(packets.data(display, true));
            }
            spawn.add(mount);
            return packets.bundle(spawn);
        }

        private void hideFrom(Player viewer) {
            if (viewers.remove(viewer)) {
                sendRemoval(viewer);
            }
        }

        private void hide() {
            viewers.forEach(this::sendRemoval);
            viewers.clear();
        }

        private void sendRemoval(Player viewer) {
            if (viewer.isOnline()) {
                try {
                    packets.send(viewer, removePacket);
                } catch (ReflectiveOperationException | LinkageError exception) {
                    plugin.getLogger().log(Level.WARNING, "Could not clear a player's harness canister displays.", exception);
                }
            }
        }
    }

    private static float radians(float degrees) {
        return (float) Math.toRadians(degrees);
    }

    /** Uses recent movement to follow the client's torso turn when the server's body yaw lags. */
    static float nextBodyYaw(float previousYaw, float lookYaw, double dx, double dz, boolean blocking, boolean swinging) {
        float targetYaw = previousYaw;
        if (swinging) {
            targetYaw = lookYaw;
        } else if (dx * dx + dz * dz > 0.05 * 0.05) {
            targetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            if (Math.abs(Location.normalizeYaw(lookYaw - targetYaw)) > 95f) {
                targetYaw += 180f;
            }
        }

        float bodyYaw = previousYaw + 0.3f * Location.normalizeYaw(targetYaw - previousYaw);
        float headTurn = Location.normalizeYaw(lookYaw - bodyYaw);
        float maxHeadTurn = blocking ? 15f : 50f;
        return Location.normalizeYaw(bodyYaw + (headTurn - Math.clamp(headTurn, -maxHeadTurn, maxHeadTurn)));
    }

    private record CanisterPose(Pose pose, float yaw, float pitch, float scale, float seatHeight) {
        private static CanisterPose of(Player wearer, Location feet, float yaw) {
            AttributeInstance scaleAttribute = wearer.getAttribute(Attribute.SCALE);
            float scale = scaleAttribute == null ? 1f : (float) scaleAttribute.getValue();
            Pose pose = wearer.getPose();
            float pitch = switch (pose) {
                case FALL_FLYING -> 90f + feet.getPitch();
                case SWIMMING -> 90f + (wearer.isInWater() ? feet.getPitch() : 0f);
                default -> 0f;
            };
            return new CanisterPose(pose, yaw, pitch, scale, (float) wearer.getHeight());
        }

        private Vector3f hip() {
            return switch (pose) {
                case SNEAKING -> new Vector3f(0f, 0.625f, -0.25f);
                case SWIMMING -> new Vector3f(0f, -0.25f, -0.30f);
                default -> new Vector3f(0f, 0.75f, 0f);
            };
        }
    }

    private record CanisterPart(Material material, float centerY, float width, float height, float depth) {
        private Transformation transformation(int side, Quaternionf tilt, CanisterPose pose) {
            Quaternionf body = new Quaternionf().rotationYXZ(radians(-pose.yaw()), radians(pose.pitch()), 0f);
            Vector3f translation = tilt.transform(new Vector3f(-width / 2f, centerY - height / 2f, -depth / 2f));
            translation.add(pose.hip()).add(side * 0.32f, -0.04f, -0.14f).mul(pose.scale());
            // The client positions block display passengers at the top of the wearer's bounding box.
            body.transform(translation).sub(0f, pose.seatHeight(), 0f);
            return new Transformation(translation, body.mul(tilt),
                    new Vector3f(width, height, depth).mul(pose.scale()), new Quaternionf());
        }
    }
}
