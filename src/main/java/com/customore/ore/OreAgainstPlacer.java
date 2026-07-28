package com.customore.ore;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.Hangable;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Ladder;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/**
 * Places a vanilla block/torch against a custom ore note-block host.
 * Needed because note-blocks consume right-clicks unless sneaking, and Paper
 * will not place when interact-block is denied.
 */
public final class OreAgainstPlacer {

    private OreAgainstPlacer() {
    }

    public static boolean isPlaceableItem(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return false;
        }
        Material type = item.getType();
        return type.isBlock() || isSpecialPlaceable(type);
    }

    private static boolean isSpecialPlaceable(Material type) {
        return type == Material.TORCH
                || type == Material.SOUL_TORCH
                || type == Material.REDSTONE_TORCH
                || type == Material.LANTERN
                || type == Material.SOUL_LANTERN;
    }

    public static boolean tryPlace(
            Player player,
            Block against,
            BlockFace face,
            ItemStack item,
            EquipmentSlot hand
    ) {
        return tryPlace(player, against, face, item, hand, null);
    }

    /**
     * @param hitCursor optional click position inside the against-block (0–1 each axis),
     *                  used for slab/stair half. Null = infer from face only.
     */
    public static boolean tryPlace(
            Player player,
            Block against,
            BlockFace face,
            ItemStack item,
            EquipmentSlot hand,
            Vector hitCursor
    ) {
        if (player == null || against == null || item == null || hand == null) {
            return false;
        }
        if (!CustomPlaceCooldown.tryAcquire(player)) {
            return false;
        }
        if (!isPlaceableItem(item)) {
            return false;
        }
        BlockFace placeFace = face == null || face == BlockFace.SELF ? BlockFace.UP : face;
        Block target = against.getRelative(placeFace);
        if (!target.isReplaceable()) {
            return false;
        }

        Material type = item.getType();
        // Doors / beds need a second cell — bail early if that cell is blocked.
        if (isDoorItem(type)) {
            Block above = target.getRelative(BlockFace.UP);
            if (!above.isReplaceable()) {
                return false;
            }
        }
        if (isBedItem(type)) {
            BlockFace bedFacing = yawToCardinal(player);
            Block head = target.getRelative(bedFacing);
            if (!head.isReplaceable()) {
                return false;
            }
        }

        BlockData data = createBlockData(player, type, placeFace, hitCursor);
        if (data == null) {
            return false;
        }
        if (!data.isSupported(target)) {
            if (!canSupport(data, target, against, placeFace)) {
                return false;
            }
        }
        if (PlaceEntityCheck.isBlocked(target, data, player)) {
            return false;
        }

        BlockState replaced = target.getState();
        BlockState replacedUpper = null;
        BlockState replacedHead = null;
        Block upper = null;
        Block head = null;

        target.setBlockData(data, false);

        if (data instanceof Door door) {
            upper = target.getRelative(BlockFace.UP);
            replacedUpper = upper.getState();
            Door top = (Door) door.clone();
            top.setHalf(Bisected.Half.TOP);
            upper.setBlockData(top, false);
        } else if (data instanceof Bed foot) {
            head = target.getRelative(foot.getFacing());
            replacedHead = head.getState();
            Bed headData = (Bed) foot.clone();
            headData.setPart(Bed.Part.HEAD);
            head.setBlockData(headData, false);
        }

        BlockPlaceEvent placeEvent = new BlockPlaceEvent(
                target, replaced, against, item.clone(), player, true, hand);
        Bukkit.getPluginManager().callEvent(placeEvent);
        if (placeEvent.isCancelled() || !placeEvent.canBuild()) {
            replaced.update(true, false);
            if (replacedUpper != null) {
                replacedUpper.update(true, false);
            }
            if (replacedHead != null) {
                replacedHead.update(true, false);
            }
            return false;
        }

        // Apply physics after plugins accept the place.
        target.setBlockData(data, true);
        if (upper != null && data instanceof Door door) {
            Door top = (Door) door.clone();
            top.setHalf(Bisected.Half.TOP);
            upper.setBlockData(top, true);
        }
        if (head != null && data instanceof Bed foot) {
            Bed headData = (Bed) foot.clone();
            headData.setPart(Bed.Part.HEAD);
            head.setBlockData(headData, true);
        }

        if (player.getGameMode() != GameMode.CREATIVE) {
            ItemStack handStack = hand == EquipmentSlot.OFF_HAND
                    ? player.getInventory().getItemInOffHand()
                    : player.getInventory().getItemInMainHand();
            if (handStack != null && handStack.getType() == item.getType()) {
                handStack.setAmount(handStack.getAmount() - 1);
            } else {
                item.setAmount(item.getAmount() - 1);
            }
        }

        player.swingHand(hand);
        try {
            target.getWorld().playSound(
                    target.getLocation().add(0.5, 0.5, 0.5),
                    data.getSoundGroup().getPlaceSound(),
                    SoundCategory.BLOCKS,
                    1.0f,
                    0.8f
            );
        } catch (Throwable ignored) {
            target.getWorld().playSound(
                    target.getLocation().add(0.5, 0.5, 0.5),
                    org.bukkit.Sound.BLOCK_STONE_PLACE,
                    SoundCategory.BLOCKS,
                    1.0f,
                    0.8f
            );
        }
        return true;
    }

    private static boolean canSupport(BlockData data, Block target, Block against, BlockFace face) {
        try {
            return against.getRelative(face).isReplaceable();
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static BlockData createBlockData(
            Player player,
            Material itemType,
            BlockFace clickedFace,
            Vector hitCursor
    ) {
        if (itemType == Material.TORCH
                || itemType == Material.SOUL_TORCH
                || itemType == Material.REDSTONE_TORCH) {
            if (clickedFace == BlockFace.UP) {
                return itemType.createBlockData();
            }
            if (clickedFace == BlockFace.DOWN) {
                return null;
            }
            Material wall = itemType == Material.SOUL_TORCH
                    ? Material.SOUL_WALL_TORCH
                    : itemType == Material.REDSTONE_TORCH
                    ? Material.REDSTONE_WALL_TORCH
                    : Material.WALL_TORCH;
            Directional directional = (Directional) wall.createBlockData();
            directional.setFacing(clickedFace);
            return directional;
        }

        if (itemType == Material.LANTERN || itemType == Material.SOUL_LANTERN) {
            Hangable hangable = (Hangable) itemType.createBlockData();
            if (clickedFace == BlockFace.DOWN) {
                hangable.setHanging(true);
            } else if (clickedFace == BlockFace.UP) {
                hangable.setHanging(false);
            } else {
                return null;
            }
            return hangable;
        }

        if (itemType == Material.WALL_TORCH
                || itemType == Material.SOUL_WALL_TORCH
                || itemType == Material.REDSTONE_WALL_TORCH) {
            if (clickedFace == BlockFace.UP || clickedFace == BlockFace.DOWN) {
                return null;
            }
            Directional directional = (Directional) itemType.createBlockData();
            directional.setFacing(clickedFace);
            return directional;
        }

        BlockData data = itemType.createBlockData();

        // Ladder / vines-style: face toward the clicked wall face.
        if (data instanceof Ladder ladder) {
            if (clickedFace == BlockFace.UP || clickedFace == BlockFace.DOWN) {
                BlockFace yaw = yawToCardinal(player);
                if (ladder.getFaces().contains(yaw)) {
                    ladder.setFacing(yaw);
                }
            } else if (ladder.getFaces().contains(clickedFace)) {
                ladder.setFacing(clickedFace);
            }
            return ladder;
        }

        if (data instanceof Slab slab) {
            slab.setType(resolveSlabType(clickedFace, hitCursor));
            return slab;
        }

        if (data instanceof Stairs stairs) {
            BlockFace facing = yawToCardinal(player);
            if (stairs.getFaces().contains(facing)) {
                stairs.setFacing(facing);
            }
            stairs.setHalf(resolveBisectedHalf(clickedFace, hitCursor));
            return stairs;
        }

        if (data instanceof Door door) {
            BlockFace facing = yawToCardinal(player);
            if (door.getFaces().contains(facing)) {
                door.setFacing(facing);
            }
            door.setHalf(Bisected.Half.BOTTOM);
            door.setOpen(false);
            // Hinge: prefer side closer to the hit (default LEFT).
            if (hitCursor != null) {
                door.setHinge(pickDoorHinge(facing, hitCursor));
            }
            return door;
        }

        if (data instanceof TrapDoor trapDoor) {
            if (clickedFace == BlockFace.UP || clickedFace == BlockFace.DOWN) {
                BlockFace facing = yawToCardinal(player);
                if (trapDoor.getFaces().contains(facing)) {
                    trapDoor.setFacing(facing);
                }
                trapDoor.setHalf(clickedFace == BlockFace.DOWN
                        ? Bisected.Half.TOP
                        : Bisected.Half.BOTTOM);
            } else if (trapDoor.getFaces().contains(clickedFace)) {
                // Wall trapdoor attaches to that face.
                trapDoor.setFacing(clickedFace);
                trapDoor.setHalf(resolveBisectedHalf(clickedFace, hitCursor));
            }
            trapDoor.setOpen(false);
            return trapDoor;
        }

        if (data instanceof Bed bed) {
            BlockFace facing = yawToCardinal(player);
            if (bed.getFaces().contains(facing)) {
                bed.setFacing(facing);
            }
            bed.setPart(Bed.Part.FOOT);
            return bed;
        }

        if (data instanceof FaceAttachable attachable) {
            if (clickedFace == BlockFace.UP) {
                attachable.setAttachedFace(FaceAttachable.AttachedFace.FLOOR);
            } else if (clickedFace == BlockFace.DOWN) {
                attachable.setAttachedFace(FaceAttachable.AttachedFace.CEILING);
            } else {
                attachable.setAttachedFace(FaceAttachable.AttachedFace.WALL);
                if (data instanceof Directional directional
                        && directional.getFaces().contains(clickedFace)) {
                    directional.setFacing(clickedFace);
                }
            }
            return data;
        }

        // Fence gates, end rods, observers, etc. — face the player look.
        if (data instanceof Directional directional) {
            BlockFace facing = preferPlayerFacing(player, clickedFace, directional);
            if (directional.getFaces().contains(facing)) {
                directional.setFacing(facing);
            }
            return directional;
        }

        if (data instanceof Orientable orientable) {
            // Logs: axis from clicked face.
            if (clickedFace == BlockFace.UP || clickedFace == BlockFace.DOWN) {
                orientable.setAxis(org.bukkit.Axis.Y);
            } else if (clickedFace == BlockFace.EAST || clickedFace == BlockFace.WEST) {
                orientable.setAxis(org.bukkit.Axis.X);
            } else {
                orientable.setAxis(org.bukkit.Axis.Z);
            }
            return orientable;
        }

        return data;
    }

    private static Slab.Type resolveSlabType(BlockFace clickedFace, Vector hitCursor) {
        if (clickedFace == BlockFace.DOWN) {
            return Slab.Type.TOP;
        }
        if (clickedFace == BlockFace.UP) {
            return Slab.Type.BOTTOM;
        }
        if (hitCursor != null && hitCursor.getY() > 0.5) {
            return Slab.Type.TOP;
        }
        return Slab.Type.BOTTOM;
    }

    private static Bisected.Half resolveBisectedHalf(BlockFace clickedFace, Vector hitCursor) {
        if (clickedFace == BlockFace.DOWN) {
            return Bisected.Half.TOP;
        }
        if (clickedFace == BlockFace.UP) {
            return Bisected.Half.BOTTOM;
        }
        if (hitCursor != null && hitCursor.getY() > 0.5) {
            return Bisected.Half.TOP;
        }
        return Bisected.Half.BOTTOM;
    }

    private static Door.Hinge pickDoorHinge(BlockFace facing, Vector hitCursor) {
        // Prefer hinge on the side the player clicked toward.
        double along = switch (facing) {
            case NORTH, SOUTH -> hitCursor.getX();
            default -> hitCursor.getZ();
        };
        return along > 0.5 ? Door.Hinge.RIGHT : Door.Hinge.LEFT;
    }

    /**
     * Wall-mounted directionals (ladders already handled) use clicked face;
     * free-standing / gates use player yaw.
     */
    private static BlockFace preferPlayerFacing(Player player, BlockFace clickedFace, Directional directional) {
        BlockFace yaw = yawToCardinal(player);
        if (directional.getFaces().contains(yaw)
                && (clickedFace == BlockFace.UP || clickedFace == BlockFace.DOWN
                || !directional.getFaces().contains(clickedFace))) {
            return yaw;
        }
        if (directional.getFaces().contains(clickedFace)) {
            return clickedFace;
        }
        BlockFace opposite = clickedFace.getOppositeFace();
        if (directional.getFaces().contains(opposite)) {
            return opposite;
        }
        return yaw;
    }

    private static BlockFace yawToCardinal(Player player) {
        if (player == null) {
            return BlockFace.SOUTH;
        }
        float yaw = player.getLocation().getYaw();
        while (yaw < 0.0f) {
            yaw += 360.0f;
        }
        yaw %= 360.0f;
        // Same mapping as vanilla place (look direction).
        if (yaw >= 315.0f || yaw < 45.0f) {
            return BlockFace.SOUTH;
        }
        if (yaw < 135.0f) {
            return BlockFace.WEST;
        }
        if (yaw < 225.0f) {
            return BlockFace.NORTH;
        }
        return BlockFace.EAST;
    }

    private static boolean isDoorItem(Material type) {
        String name = type.name();
        return name.endsWith("_DOOR") && !name.endsWith("_TRAPDOOR");
    }

    private static boolean isBedItem(Material type) {
        return type.name().endsWith("_BED");
    }
}
