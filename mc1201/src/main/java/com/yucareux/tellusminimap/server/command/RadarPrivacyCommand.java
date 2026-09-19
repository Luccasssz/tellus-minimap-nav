package com.yucareux.tellusminimap.server.command;

import com.mojang.brigadier.CommandDispatcher;
import com.yucareux.tellusminimap.compat.TellusWorldBridge;
import com.yucareux.tellusminimap.compat.ServerMinecraftCompat;
import com.yucareux.tellusminimap.geo.EarthProjection;
import com.yucareux.tellusminimap.player.RadarPrivacy;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** Self-service radar privacy and Tellus projection diagnostics; usable without a client mod. */
public final class RadarPrivacyCommand {
   private RadarPrivacyCommand() {}

   public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
      dispatcher.register(Commands.literal("tellusminimap")
         .then(Commands.literal("radar")
            .then(Commands.literal("hide").executes(context -> set(context.getSource(), true)))
            .then(Commands.literal("show").executes(context -> set(context.getSource(), false)))
            .then(Commands.literal("status").executes(context -> status(context.getSource()))))
         .then(Commands.literal("geo")
            .then(Commands.literal("check").executes(context -> geoCheck(context.getSource())))));
   }

   private static int set(CommandSourceStack source, boolean hidden) {
      try {
         ServerPlayer player = source.getPlayerOrException();
         RadarPrivacy.setHidden(player, hidden);
         source.sendSuccess(() -> Component.literal(hidden
            ? "Tellus Minimap radar privacy: hidden. Other players will not receive your radar marker."
            : "Tellus Minimap radar privacy: visible. Your marker follows the server radar policy."), false);
         return 1;
      } catch (Exception error) {
         source.sendFailure(Component.literal("This command must be run by a player."));
         return 0;
      }
   }

   private static int status(CommandSourceStack source) {
      try {
         ServerPlayer player = source.getPlayerOrException();
         boolean hidden = RadarPrivacy.isHidden(player);
         source.sendSuccess(() -> Component.literal("Tellus Minimap radar privacy: " + (hidden ? "hidden" : "visible") + "."), false);
         return hidden ? 2 : 1;
      } catch (Exception error) {
         source.sendFailure(Component.literal("This command must be run by a player."));
         return 0;
      }
   }

   private static int geoCheck(CommandSourceStack source) {
      try {
         ServerPlayer player = source.getPlayerOrException();
         var level = ServerMinecraftCompat.level(player);
         var info = TellusWorldBridge.worldInfo(level);
         var actual = TellusWorldBridge.geoPoint(level, player.getX(), player.getZ());
         if (info.isEmpty() || actual.isEmpty()) {
            source.sendFailure(Component.literal("Tellus Minimap geo check: this is not a compatible Tellus world."));
            return 0;
         }
         TellusWorldBridge.WorldInfo world = info.get();
         TellusWorldBridge.GeoPoint measured = actual.get();
         double predictedLat = EarthProjection.blockZToLat(
            player.getZ(), world.worldScale(), world.projectionMode(), world.originLatitude());
         double predictedLon = EarthProjection.blockXToLongitude(
            player.getX(), world.worldScale(), world.originLongitude());
         double latError = Math.abs(predictedLat - measured.latitude());
         double lonError = wrappedLongitudeError(predictedLon, measured.longitude());
         boolean ok = latError <= 1.0E-5 && lonError <= 1.0E-5;
         String text = String.format(java.util.Locale.ROOT,
            "Tellus Minimap geo check: %s | mode=%s scale=%.6f origin=(%.8f, %.8f) | Tellus=(%.8f, %.8f) predicted=(%.8f, %.8f) | error=(%.3g°, %.3g°)",
            ok ? "PASS" : "MISMATCH", world.projectionMode(), world.worldScale(), world.originLatitude(), world.originLongitude(),
            measured.latitude(), measured.longitude(), predictedLat, predictedLon, latError, lonError);
         if (ok) source.sendSuccess(() -> Component.literal(text), false); else source.sendFailure(Component.literal(text));
         return ok ? 1 : 0;
      } catch (Exception error) {
         source.sendFailure(Component.literal("Tellus Minimap geo check must be run by a player in a compatible Tellus world."));
         return 0;
      }
   }

   private static double wrappedLongitudeError(double a, double b) {
      double delta = Math.abs(a - b) % 360.0;
      return delta > 180.0 ? 360.0 - delta : delta;
   }
}
