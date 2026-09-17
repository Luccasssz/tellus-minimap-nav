package com.yucareux.tellusminimap.runtime;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Shared HTTP redirect and destination-safety rules.
 *
 * <p>The transport owns connection lifecycle, cancellation and body handling. This policy owns only
 * security invariants that must not drift between regular data requests and map-tile requests.</p>
 */
public final class HttpSecurityPolicy {
   private static final int MAX_REDIRECTS = 5;
   private static final Set<String> SENSITIVE_REDIRECT_HEADERS = Set.of(
      "authorization", "proxy-authorization", "cookie", "cookie2"
   );

   private HttpSecurityPolicy() {}

   public static RedirectState start(URI uri, Map<String, String> headers) throws IOException {
      URI current = validateHttpUri(uri);
      return new RedirectState(current, resolvesOnlyPrivateOrLocal(current), sanitizedHeaders(headers), 0);
   }

   public static boolean isRedirect(int status) {
      return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
   }

   public static URI validateHttpUri(URI uri) throws IOException {
      Objects.requireNonNull(uri, "uri");
      String scheme = uri.getScheme();
      if (!("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))) {
         throw new IOException("unsupported URL scheme");
      }
      if (uri.getHost() == null || uri.getHost().isBlank()) throw new IOException("URL host is missing");
      if (uri.getUserInfo() != null) throw new IOException("URL user-info is not allowed");
      return uri.normalize();
   }

   public record RedirectState(URI uri, boolean initialPrivate, Map<String, String> headers, int redirects) {
      public RedirectState {
         uri = Objects.requireNonNull(uri, "uri");
         headers = headers == null ? Map.of() : headers;
         if (redirects < 0) throw new IllegalArgumentException("redirect count must be non-negative");
      }

      public RedirectState follow(String location) throws IOException {
         if (this.redirects >= MAX_REDIRECTS) throw new IOException("too many HTTP redirects");
         if (location == null || location.isBlank()) throw new IOException("redirect response missing Location");
         URI next = validateHttpUri(this.uri.resolve(location.trim()));
         if ("https".equalsIgnoreCase(this.uri.getScheme()) && "http".equalsIgnoreCase(next.getScheme())) {
            throw new IOException("refusing HTTPS to HTTP redirect downgrade");
         }
         if (!this.initialPrivate && resolvesAnyPrivateOrLocal(next)) {
            throw new IOException("refusing redirect from a public endpoint to a private/local address");
         }
         Map<String, String> nextHeaders = sameOrigin(this.uri, next) ? this.headers : stripSensitive(this.headers);
         return new RedirectState(next, this.initialPrivate, nextHeaders, this.redirects + 1);
      }
   }

   private static Map<String, String> sanitizedHeaders(Map<String, String> headers) {
      if (headers == null || headers.isEmpty()) return Map.of();
      LinkedHashMap<String, String> copy = new LinkedHashMap<>();
      headers.forEach((key, value) -> {
         if (key != null && !key.isBlank() && value != null) copy.put(key, value);
      });
      return Collections.unmodifiableMap(copy);
   }

   private static Map<String, String> stripSensitive(Map<String, String> headers) {
      if (headers.isEmpty()) return headers;
      LinkedHashMap<String, String> copy = new LinkedHashMap<>();
      headers.forEach((key, value) -> {
         if (!SENSITIVE_REDIRECT_HEADERS.contains(key.toLowerCase(Locale.ROOT))) copy.put(key, value);
      });
      return Collections.unmodifiableMap(copy);
   }

   private static boolean sameOrigin(URI a, URI b) {
      return a.getScheme().equalsIgnoreCase(b.getScheme())
         && Objects.equals(a.getHost().toLowerCase(Locale.ROOT), b.getHost().toLowerCase(Locale.ROOT))
         && effectivePort(a) == effectivePort(b);
   }

   private static int effectivePort(URI uri) {
      if (uri.getPort() >= 0) return uri.getPort();
      return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
   }

   /** Rejects destinations whose DNS answer contains any private, loopback, link-local or special-use address. */
   public static void requirePublicDestination(URI uri) throws IOException {
      URI checked = validateHttpUri(uri);
      if (resolvesAnyPrivateOrLocal(checked)) {
         throw new IOException("refusing private/local HTTP destination");
      }
   }

   /** True only when every resolved address is non-public. */
   private static boolean resolvesOnlyPrivateOrLocal(URI uri) throws IOException {
      InetAddress[] addresses = resolvedAddresses(uri);
      for (InetAddress address : addresses) {
         if (isPublicAddress(address)) return false;
      }
      return true;
   }

   /** True when any DNS answer could route the connection to a non-public destination. */
   private static boolean resolvesAnyPrivateOrLocal(URI uri) throws IOException {
      InetAddress[] addresses = resolvedAddresses(uri);
      for (InetAddress address : addresses) {
         if (!isPublicAddress(address)) return true;
      }
      return false;
   }

   private static InetAddress[] resolvedAddresses(URI uri) throws IOException {
      InetAddress[] addresses = InetAddress.getAllByName(uri.getHost());
      if (addresses.length == 0) throw new IOException("URL host did not resolve");
      return addresses;
   }

   private static boolean isPublicAddress(InetAddress address) {
      if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
         || address.isSiteLocalAddress() || address.isMulticastAddress()) return false;
      byte[] raw = address.getAddress();
      if (address instanceof Inet4Address && raw.length == 4) {
         int a = raw[0] & 255, b = raw[1] & 255;
         // RFC 6598 CGNAT, benchmarking, documentation/experimental/reserved ranges.
         if (a == 100 && b >= 64 && b <= 127) return false;
         if (a == 192 && b == 0) return false;
         if (a == 198 && (b == 18 || b == 19)) return false;
         if (a >= 224) return false;
         return true;
      }
      if (address instanceof Inet6Address && raw.length == 16) {
         int first = raw[0] & 255;
         // fc00::/7 ULA; IPv4-mapped addresses are classified by Java as IPv4 in normal resolution.
         if ((first & 0xFE) == 0xFC) return false;
         return true;
      }
      return false;
   }
}
