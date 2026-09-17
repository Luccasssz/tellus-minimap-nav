package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.client.config.ClientConfig;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Builds adaptive image transport candidates.
 *
 * <p>No country is hard-coded as "blocked". The direct CDN URL is normally tried first. If that
 * host fails, the failure is remembered for a short session window and all configured media
 * gateways are moved ahead of the direct URL. Multiple gateways are supported so a player or
 * modpack can provide a network-near mirror and a global fallback without changing the mod.</p>
 */
public final class MediaUrlResolver {
   private static final Map<String, FailureWindow> DIRECT_FAILURES = new ConcurrentHashMap<>();
   private static final long FAILURE_WINDOW_NANOS = 10L * 60L * 1_000_000_000L;
   private static final int PROXY_FIRST_AFTER_FAILURES = 1;

   private MediaUrlResolver() {}

   public static List<String> candidates(String originalUrl) {
      String original = originalUrl == null ? "" : originalUrl.trim();
      if (original.isBlank()) return List.of();
      List<String> proxyBases = ClientConfig.configuredMediaProxyEndpoints();
      if (proxyBases.isEmpty() || isAnyProxy(original, proxyBases)) return List.of(original);

      LinkedHashSet<String> proxies = new LinkedHashSet<>();
      String encoded = URLEncoder.encode(original, StandardCharsets.UTF_8);
      for (String proxyBase : proxyBases) {
         if (!proxyBase.isBlank()) proxies.add(proxyBase + "/media/proxy?url=" + encoded);
      }
      if (proxies.isEmpty()) return List.of(original);

      LinkedHashSet<String> ordered = new LinkedHashSet<>();
      String host = host(original);
      boolean configuredProxyFirst = Boolean.getBoolean("tellusminimap.media.proxyFirst");
      boolean adaptiveProxyFirst = directFailureCount(host) >= PROXY_FIRST_AFTER_FAILURES;
      if (configuredProxyFirst || adaptiveProxyFirst) {
         ordered.addAll(proxies);
         ordered.add(original);
      } else {
         ordered.add(original);
         ordered.addAll(proxies);
      }
      return List.copyOf(ordered);
   }

   public static List<String> mergeCandidates(List<String> sourceUrls) {
      if (sourceUrls == null || sourceUrls.isEmpty()) return List.of();
      LinkedHashSet<String> merged = new LinkedHashSet<>();
      for (String url : sourceUrls) merged.addAll(candidates(url));
      return List.copyOf(merged);
   }

   static void noteDirectFailure(String candidateUrl) {
      if (candidateUrl == null || candidateUrl.isBlank() || isAnyProxy(candidateUrl, ClientConfig.configuredMediaProxyEndpoints())) return;
      String host = host(candidateUrl);
      if (host.isBlank()) return;
      long now = System.nanoTime();
      DIRECT_FAILURES.compute(host, (key, existing) -> {
         if (existing == null || now - existing.firstFailureNanos() > FAILURE_WINDOW_NANOS) {
            return new FailureWindow(now, 1);
         }
         return new FailureWindow(existing.firstFailureNanos(), Math.min(8, existing.failures() + 1));
      });
   }

   static void noteDirectSuccess(String candidateUrl) {
      if (candidateUrl == null || candidateUrl.isBlank() || isAnyProxy(candidateUrl, ClientConfig.configuredMediaProxyEndpoints())) return;
      String host = host(candidateUrl);
      if (!host.isBlank()) DIRECT_FAILURES.remove(host);
   }

   public static void clearSession() {
      DIRECT_FAILURES.clear();
   }

   private static int directFailureCount(String host) {
      if (host == null || host.isBlank()) return 0;
      FailureWindow window = DIRECT_FAILURES.get(host);
      if (window == null) return 0;
      if (System.nanoTime() - window.firstFailureNanos() > FAILURE_WINDOW_NANOS) {
         DIRECT_FAILURES.remove(host, window);
         return 0;
      }
      return window.failures();
   }

   static boolean isAnyProxy(String url, List<String> proxyBases) {
      if (url == null || proxyBases == null) return false;
      for (String proxyBase : proxyBases) {
         if (proxyBase == null || proxyBase.isBlank()) continue;
         String normalized = proxyBase.endsWith("/") ? proxyBase.substring(0, proxyBase.length() - 1) : proxyBase;
         if (url.startsWith(normalized + "/media/proxy?")) return true;
      }
      return false;
   }

   private static String host(String url) {
      try {
         String host = URI.create(url).getHost();
         return host == null ? "" : host.toLowerCase(Locale.ROOT);
      } catch (RuntimeException ignored) {
         return "";
      }
   }

   private record FailureWindow(long firstFailureNanos, int failures) {}
}
