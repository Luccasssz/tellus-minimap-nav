package com.yucareux.tellusminimap.common.player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Computes compact full/delta snapshots without knowing any Minecraft networking API. */
public final class PlayerSnapshotDelta {
    private PlayerSnapshotDelta() {}

    public static Result diff(Map<UUID, PlayerWirePosition> previous, List<PlayerWirePosition> current, boolean forceFull) {
        Map<UUID, PlayerWirePosition> oldMap = previous == null ? Map.of() : previous;
        LinkedHashMap<UUID, PlayerWirePosition> currentMap = new LinkedHashMap<>();
        if (current != null) {
            for (PlayerWirePosition position : current) {
                if (position != null) currentMap.put(position.uuid(), position);
            }
        }

        if (forceFull) {
            return new Result(true, List.copyOf(currentMap.values()), List.of(), Map.copyOf(currentMap));
        }

        ArrayList<PlayerWirePosition> upserts = new ArrayList<>();
        for (PlayerWirePosition position : currentMap.values()) {
            PlayerWirePosition old = oldMap.get(position.uuid());
            if (position.materiallyDifferent(old)) upserts.add(position);
        }

        ArrayList<UUID> removed = new ArrayList<>();
        Set<UUID> currentIds = currentMap.keySet();
        for (UUID oldId : oldMap.keySet()) {
            if (!currentIds.contains(oldId)) removed.add(oldId);
        }

        return new Result(false, List.copyOf(upserts), List.copyOf(removed), Map.copyOf(currentMap));
    }

    public record Result(boolean full, List<PlayerWirePosition> upserts, List<UUID> removed, Map<UUID, PlayerWirePosition> nextState) {
        public boolean hasChanges() { return this.full || !this.upserts.isEmpty() || !this.removed.isEmpty(); }
    }
}
