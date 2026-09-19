package com.yucareux.tellusminimap.player;

import com.yucareux.tellusminimap.TellusMinimap;
import com.yucareux.tellusminimap.common.player.PlayerRadarSettings;
import com.yucareux.tellusminimap.common.player.PlayerSnapshotDelta;
import com.yucareux.tellusminimap.common.player.PlayerWirePosition;
import com.yucareux.tellusminimap.common.player.RadarPolicy;
import com.yucareux.tellusminimap.common.player.SpatialBucketIndex;
import com.yucareux.tellusminimap.compat.TellusWorldBridge;
import com.yucareux.tellusminimap.compat.ServerMinecraftCompat;
import com.yucareux.tellusminimap.common.network.PlayerPositionsUpdate;
import com.yucareux.tellusminimap.network.ServerNetworkBridge;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.Team;

/**
 * Server-authoritative player radar broadcaster.
 *
 * <p>Each Tellus player's geographic coordinate is projected once per broadcast cycle. LOCAL
 * recipients query a spatial bucket index instead of scanning every player, and clients receive
 * periodic full snapshots with compact deltas in between.</p>
 */
public final class PlayerPositionBroadcaster {
   private static final int UPDATE_INTERVAL_TICKS = 10;
   private static final int MAX_PLAYERS_PER_PACKET = PlayerPositionsUpdate.MAX_PLAYERS;
   private static final Map<UUID, RecipientState> RECIPIENT_STATES = new HashMap<>();
   private static int ticks;
   private static PlayerRadarSettings settings = PlayerRadarSettings.DEFAULT;

   private PlayerPositionBroadcaster() {}

   public static void configure(Path configDir) {
      settings = PlayerRadarSettings.load(configDir);
      TellusMinimap.LOGGER.info(
         "Player radar policy={} radius={} includeSpectators={} hideInvisible={} fullEvery={}",
         settings.policy(), settings.localRadiusBlocks(), settings.includeSpectators(), settings.hideInvisible(),
         settings.fullSnapshotEveryBroadcasts()
      );
   }

   public static void reset() {
      ticks = 0;
      RECIPIENT_STATES.clear();
   }

   public static void forget(UUID playerId) {
      if (playerId != null) RECIPIENT_STATES.remove(playerId);
   }

   public static void tick(MinecraftServer server) {
      if (++ticks < UPDATE_INTERVAL_TICKS) return;
      ticks = 0;

      IdentityHashMap<ServerLevel, List<ServerPlayer>> playersByLevel = new IdentityHashMap<>();
      for (ServerPlayer player : server.getPlayerList().getPlayers()) {
         if (player == null || player.isRemoved()) continue;
         playersByLevel.computeIfAbsent(ServerMinecraftCompat.level(player), ignored -> new ArrayList<>()).add(player);
      }

      IdentityHashMap<ServerLevel, LevelSnapshot> snapshots = new IdentityHashMap<>();
      for (var entry : playersByLevel.entrySet()) {
         ServerLevel level = entry.getKey();
         if (TellusWorldBridge.isTellusWorld(level)) snapshots.put(level, buildLevelSnapshot(entry.getValue()));
      }

      for (ServerPlayer recipient : server.getPlayerList().getPlayers()) {
         if (recipient == null || recipient.isRemoved()) continue;
         if (!ServerNetworkBridge.canSendPlayerPositions(recipient)) continue;
         LevelSnapshot snapshot = snapshots.get(ServerMinecraftCompat.level(recipient));
         if (snapshot == null) sendInactive(recipient); else sendSnapshot(recipient, snapshot, false);
      }
   }

   public static void sendNow(ServerPlayer recipient) {
      if (recipient == null || !ServerNetworkBridge.canSendPlayerPositions(recipient)) return;
      if (!TellusWorldBridge.isTellusWorld(ServerMinecraftCompat.level(recipient))) {
         sendInactive(recipient);
         return;
      }
      sendSnapshot(recipient, buildLevelSnapshot(ServerMinecraftCompat.level(recipient).players()), true);
   }

   private static LevelSnapshot buildLevelSnapshot(List<ServerPlayer> levelPlayers) {
      ArrayList<PlayerSample> samples = new ArrayList<>();
      if (levelPlayers != null) {
         for (ServerPlayer player : levelPlayers) {
            if (player == null || player.isRemoved() || !visibleByPrivacy(player)) continue;
            TellusWorldBridge.geoPoint(ServerMinecraftCompat.level(player), player.getX(), player.getZ()).ifPresent(point ->
               samples.add(new PlayerSample(
                  player,
                  player.getX(),
                  player.getZ(),
                  teamName(player),
                  PlayerWirePosition.of(player.getUUID(), ServerMinecraftCompat.playerName(player), point.latitude(), point.longitude(), player.getYRot())
               ))
            );
         }
      }
      SpatialBucketIndex<PlayerSample> index = new SpatialBucketIndex<>(128.0, PlayerSample::x, PlayerSample::z);
      LinkedHashMap<String, ArrayList<PlayerSample>> mutableTeams = new LinkedHashMap<>();
      for (PlayerSample sample : samples) {
         index.add(sample);
         if (!sample.teamName().isBlank()) {
            mutableTeams.computeIfAbsent(sample.teamName(), ignored -> new ArrayList<>()).add(sample);
         }
      }
      LinkedHashMap<String, List<PlayerSample>> teamIndex = new LinkedHashMap<>();
      for (var entry : mutableTeams.entrySet()) teamIndex.put(entry.getKey(), List.copyOf(entry.getValue()));
      return new LevelSnapshot(List.copyOf(samples), index, Map.copyOf(teamIndex));
   }

   private static void sendSnapshot(ServerPlayer recipient, LevelSnapshot snapshot, boolean forceFull) {
      List<PlayerSample> visible = visibleSamples(recipient, snapshot);
      ArrayList<PlayerWirePosition> current = new ArrayList<>(Math.max(0, visible.size() - 1));
      for (PlayerSample sample : visible) {
         if (sample.player() == recipient) continue;
         current.add(sample.wire());
      }

      RecipientState state = RECIPIENT_STATES.computeIfAbsent(recipient.getUUID(), ignored -> new RecipientState());
      boolean periodicFull = state.broadcastsSinceFull >= settings.fullSnapshotEveryBroadcasts();
      PlayerSnapshotDelta.Result delta = PlayerSnapshotDelta.diff(
         state.previous, current, forceFull || !state.initialized || periodicFull
      );
      state.previous = delta.nextState();
      state.initialized = true;
      if (delta.full()) state.broadcastsSinceFull = 0; else state.broadcastsSinceFull++;

      if (!delta.hasChanges()) return;
      sendChunked(recipient, delta);
   }

   private static List<PlayerSample> visibleSamples(ServerPlayer recipient, LevelSnapshot snapshot) {
      RadarPolicy policy = settings.policy();
      if (policy == RadarPolicy.OFF) return List.of();
      if (policy == RadarPolicy.ALL) {
         // ALL means the complete geographic world snapshot, not merely the nearest packet-sized
         // subset. Transport chunking happens after delta calculation so distant players never
         // disappear just because the server has more than 128 visible players.
         return snapshot.samples();
      }
      if (policy == RadarPolicy.LOCAL) {
         return snapshot.index().withinNearest(recipient.getX(), recipient.getZ(), settings.localRadiusBlocks(), MAX_PLAYERS_PER_PACKET + 1);
      }

      String team = teamName(recipient);
      if (team.isBlank()) return List.of();
      return snapshot.teamIndex().getOrDefault(team, List.of());
   }

   private static void sendChunked(ServerPlayer recipient, PlayerSnapshotDelta.Result delta) {
      List<PlayerWirePosition> upserts = delta.upserts() == null ? List.of() : delta.upserts();
      List<UUID> removed = delta.removed() == null ? List.of() : delta.removed();

      if (delta.full()) {
         if (upserts.isEmpty()) {
            ServerNetworkBridge.sendPlayerPositions(recipient, PlayerPositionsUpdate.empty());
            return;
         }
         int offset = 0;
         boolean first = true;
         while (offset < upserts.size()) {
            int end = Math.min(upserts.size(), offset + PlayerPositionsUpdate.MAX_PLAYERS);
            List<PlayerWirePosition> chunk = List.copyOf(upserts.subList(offset, end));
            ServerNetworkBridge.sendPlayerPositions(recipient, first
               ? PlayerPositionsUpdate.full(chunk)
               : PlayerPositionsUpdate.delta(chunk, List.of()));
            first = false;
            offset = end;
         }
         return;
      }

      int upsertOffset = 0;
      int removedOffset = 0;
      do {
         int upsertEnd = Math.min(upserts.size(), upsertOffset + PlayerPositionsUpdate.MAX_PLAYERS);
         int removedEnd = Math.min(removed.size(), removedOffset + PlayerPositionsUpdate.MAX_REMOVED);
         List<PlayerWirePosition> upsertChunk = upsertOffset < upsertEnd
            ? List.copyOf(upserts.subList(upsertOffset, upsertEnd)) : List.of();
         List<UUID> removedChunk = removedOffset < removedEnd
            ? List.copyOf(removed.subList(removedOffset, removedEnd)) : List.of();
         ServerNetworkBridge.sendPlayerPositions(recipient, PlayerPositionsUpdate.delta(upsertChunk, removedChunk));
         upsertOffset = upsertEnd;
         removedOffset = removedEnd;
      } while (upsertOffset < upserts.size() || removedOffset < removed.size());
   }

   private static List<PlayerSample> nearestSamples(ServerPlayer recipient, List<PlayerSample> candidates, int limit) {
      if (recipient == null || candidates == null || candidates.isEmpty() || limit <= 0) return List.of();
      if (candidates.size() <= limit) return candidates;

      Comparator<PlayerSample> byDistance = Comparator.comparingDouble(sample -> distanceSquared(recipient, sample));
      PriorityQueue<PlayerSample> nearest = new PriorityQueue<>(limit, byDistance.reversed());
      for (PlayerSample sample : candidates) {
         if (sample == null) continue;
         if (nearest.size() < limit) {
            nearest.add(sample);
            continue;
         }
         if (byDistance.compare(sample, nearest.peek()) < 0) {
            nearest.poll();
            nearest.add(sample);
         }
      }
      ArrayList<PlayerSample> result = new ArrayList<>(nearest);
      result.sort(byDistance);
      return result;
   }

   private static double distanceSquared(ServerPlayer recipient, PlayerSample sample) {
      double dx = sample.x() - recipient.getX();
      double dz = sample.z() - recipient.getZ();
      return dx * dx + dz * dz;
   }

   private static boolean visibleByPrivacy(ServerPlayer player) {
      if (player == null || player.isRemoved()) return false;
      if (!settings.includeSpectators() && player.isSpectator()) return false;
      if (settings.hideInvisible() && player.isInvisible()) return false;
      return !RadarPrivacy.isHidden(player);
   }

   private static String teamName(ServerPlayer player) {
      Team team = player == null ? null : player.getTeam();
      return team == null ? "" : team.getName();
   }

   private static void sendInactive(ServerPlayer recipient) {
      RecipientState state = RECIPIENT_STATES.computeIfAbsent(recipient.getUUID(), ignored -> new RecipientState());
      // Establish an authoritative empty snapshot once, then keep the state so normal ticks do not
      // repeatedly resend the same empty full packet while the player remains outside a Tellus world.
      if (state.initialized && state.previous.isEmpty()) return;
      state.previous = Map.of();
      state.initialized = true;
      state.broadcastsSinceFull = 0;
      ServerNetworkBridge.sendPlayerPositions(recipient, PlayerPositionsUpdate.empty());
   }

   private record PlayerSample(ServerPlayer player, double x, double z, String teamName, PlayerWirePosition wire) {}
   private record LevelSnapshot(
      List<PlayerSample> samples,
      SpatialBucketIndex<PlayerSample> index,
      Map<String, List<PlayerSample>> teamIndex
   ) {}

   private static final class RecipientState {
      private Map<UUID, PlayerWirePosition> previous = Map.of();
      private int broadcastsSinceFull = Integer.MAX_VALUE;
      private boolean initialized;
   }
}
