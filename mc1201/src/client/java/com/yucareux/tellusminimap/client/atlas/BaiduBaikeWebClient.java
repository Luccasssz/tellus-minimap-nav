package com.yucareux.tellusminimap.client.atlas;

import com.yucareux.tellusminimap.runtime.DataHttpTransport;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Read-only fallback for public Baidu Baike item pages when the official AppBuilder API key is not
 * configured. It intentionally uses only public HTTPS pages and fails closed on anti-bot/safety
 * verification pages. The official API remains the preferred and more stable integration.
 */
final class BaiduBaikeWebClient {
   private static final int MAX_HTML_BYTES = 4 * 1024 * 1024;
   private static final int MAX_FULL_CHARS = 24_000;
   private static final Pattern TAG_PATTERN = Pattern.compile("(?is)<(?:meta|link)\\b[^>]*>");
   private static final Pattern ATTR_PATTERN = Pattern.compile("(?is)([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*=\\s*([\\\"'])(.*?)\\2");
   private static final Pattern TITLE_PATTERN = Pattern.compile("(?is)<title\\b[^>]*>(.*?)</title>");
   private static final Pattern IMG_TAG_PATTERN = Pattern.compile("(?is)<img\\b[^>]*>");
   private static final Pattern P_PATTERN = Pattern.compile("(?is)<p\\b[^>]*>(.*?)</p>");
   private static final Pattern DIV_TEXT_PATTERN = Pattern.compile(
      "(?is)<div\\b[^>]*class\\s*=\\s*[\\\"'][^\\\"']*(?:para|lemma-summary|summary)[^\\\"']*[\\\"'][^>]*>(.*?)</div>"
   );
   private static final Pattern ENTITY_PATTERN = Pattern.compile("&#(x?[0-9a-fA-F]+);");

   private BaiduBaikeWebClient() {}

   static Page fetch(String requestedTitle, DataHttpTransport.RequestGroup requests, long generation) throws IOException {
      String title = clean(requestedTitle);
      if (title.isBlank()) return Page.EMPTY;
      String encoded = URLEncoder.encode(title, StandardCharsets.UTF_8).replace("+", "%20");
      IOException lastError = null;
      for (String base : List.of("https://wapbaike.baidu.com/item/", "https://baike.baidu.com/item/")) {
         if (!requests.isCurrent(generation)) throw new DataHttpTransport.RequestCancelledException();
         try {
            Page page = fetchPage(title, URI.create(base + encoded), requests, generation);
            if (!page.empty()) return page;
         } catch (IOException error) {
            lastError = error;
         }
      }
      if (lastError != null) throw lastError;
      return Page.EMPTY;
   }

   private static Page fetchPage(
      String requestedTitle, URI uri, DataHttpTransport.RequestGroup requests, long generation
   ) throws IOException {
      DataHttpTransport.Response response = DataHttpTransport.get(
         uri, requests, generation, 3500, 7000, MAX_HTML_BYTES,
         "TellusMinimap/0.0.1 (Minecraft Mod; Baidu Baike read-only fallback)",
         Map.of("Accept", "text/html,application/xhtml+xml", "Accept-Language", "zh-CN,zh;q=0.9")
      );
      if (response.status() != 200) throw new IOException("HTTP " + response.status());
      Page page = parse(requestedTitle, response.utf8());
      if (page.empty()) return page;
      String finalUrl = response.finalUri().toString();
      return page.sourceUrl().isBlank() && isHttpUrl(finalUrl) ? page.withSourceUrl(finalUrl) : page;
   }

   /** Pure parser used by local regression fixtures. */
   static Page parse(String requestedTitle, String html) {
      String source = html == null ? "" : html;
      if (source.isBlank() || looksBlocked(source)) return Page.EMPTY;

      Map<String, String> meta = new LinkedHashMap<>();
      String canonical = "";
      Matcher tags = TAG_PATTERN.matcher(source);
      while (tags.find()) {
         String tag = tags.group();
         Map<String, String> attrs = attributes(tag);
         String name = lower(first(attrs, "name", "property"));
         String content = clean(attrs.get("content"));
         if (!name.isBlank() && !content.isBlank()) meta.putIfAbsent(name, decodeEntities(content));
         String rel = lower(attrs.get("rel"));
         String href = clean(attrs.get("href"));
         if (canonical.isBlank() && rel.contains("canonical") && isHttpUrl(href)) canonical = href;
      }

      String title = firstNonBlank(meta.get("og:title"), meta.get("twitter:title"));
      if (title.isBlank()) {
         Matcher matcher = TITLE_PATTERN.matcher(source);
         if (matcher.find()) title = stripHtml(matcher.group(1));
      }
      title = cleanupTitle(title);
      String requested = clean(requestedTitle);
      // Fail closed when the response does not identify its own entry title. Assuming the
      // requested title here can turn redirects/error shells into false encyclopedia hits.
      if (title.isBlank() || !titleMatches(requested, title)) return Page.EMPTY;

      String description = firstNonBlank(meta.get("description"), meta.get("og:description"), meta.get("twitter:description"));
      description = normalizeText(description);
      String image = normalizeUrl(firstNonBlank(meta.get("og:image"), meta.get("twitter:image")));
      if (image.isBlank() || !isTrustedBaikeImage(image)) {
         image = firstTrustedImage(source);
      }

      LinkedHashSet<String> paragraphs = new LinkedHashSet<>();
      collectTextBlocks(source, P_PATTERN, paragraphs);
      collectTextBlocks(source, DIV_TEXT_PATTERN, paragraphs);
      List<String> useful = new ArrayList<>();
      int chars = 0;
      for (String paragraph : paragraphs) {
         String text = normalizeText(paragraph);
         if (!usefulParagraph(text)) continue;
         int room = MAX_FULL_CHARS - chars;
         if (room <= 0) break;
         if (text.length() > room) text = text.substring(0, room).trim();
         useful.add(text);
         chars += text.length() + 2;
      }
      String fullText = String.join("\n\n", useful).trim();
      String summary = description;
      if (summary.isBlank() && !fullText.isBlank()) summary = truncate(fullText, 1200);
      if (summary.isBlank()) return Page.EMPTY;

      List<GeoSection> sections = fullText.isBlank() ? List.of() : List.of(new GeoSection(
         "百科正文", fullText, "百度百科", canonical, "zh", "", false
      ));
      return new Page(title, description, summary, image, canonical, sections);
   }

   private static void collectTextBlocks(String html, Pattern pattern, Set<String> output) {
      Matcher matcher = pattern.matcher(html);
      while (matcher.find() && output.size() < 160) {
         String text = stripHtml(matcher.group(1));
         if (!text.isBlank()) output.add(text);
      }
   }

   private static boolean usefulParagraph(String text) {
      if (text == null || text.length() < 35) return false;
      String lower = text.toLowerCase(Locale.ROOT);
      if (lower.contains("百度百科") && (lower.contains("用户协议") || lower.contains("隐私") || lower.contains("帮助"))) return false;
      if (text.contains("安全验证") || text.contains("验证码") || text.contains("登录百度帐号")) return false;
      return true;
   }

   private static boolean looksBlocked(String html) {
      String compact = html.replaceAll("\\s+", "");
      return compact.contains("百度安全验证")
         || compact.contains("请输入验证码")
         || compact.contains("网络环境存在异常")
         || compact.contains("访问验证");
   }

   private static Map<String, String> attributes(String tag) {
      Map<String, String> out = new LinkedHashMap<>();
      Matcher matcher = ATTR_PATTERN.matcher(tag);
      while (matcher.find()) out.put(lower(matcher.group(1)), matcher.group(3));
      return out;
   }

   private static String stripHtml(String value) {
      String text = value == null ? "" : value;
      text = text.replaceAll("(?is)<script\\b[^>]*>.*?</script>", " ")
         .replaceAll("(?is)<style\\b[^>]*>.*?</style>", " ")
         .replaceAll("(?is)<br\\s*/?>", "\n")
         .replaceAll("(?is)</p\\s*>", "\n")
         .replaceAll("(?is)<[^>]+>", " ");
      return normalizeText(decodeEntities(text));
   }

   private static String decodeEntities(String value) {
      String text = value == null ? "" : value;
      text = text.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
         .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'");
      Matcher matcher = ENTITY_PATTERN.matcher(text);
      StringBuffer out = new StringBuffer();
      while (matcher.find()) {
         try {
            String raw = matcher.group(1);
            int codePoint = raw.startsWith("x") || raw.startsWith("X")
               ? Integer.parseInt(raw.substring(1), 16) : Integer.parseInt(raw, 10);
            matcher.appendReplacement(out, Matcher.quoteReplacement(new String(Character.toChars(codePoint))));
         } catch (RuntimeException invalid) {
            matcher.appendReplacement(out, Matcher.quoteReplacement(matcher.group()));
         }
      }
      matcher.appendTail(out);
      return out.toString();
   }

   private static String cleanupTitle(String value) {
      String title = normalizeText(value);
      title = title.replaceFirst("(?i)[_\\-—–]?百度百科$", "").trim();
      return title;
   }

   private static boolean titleMatches(String requested, String actual) {
      return GeoTitleAliases.equivalent(requested, actual);
   }

   private static String compact(String value) {
      return GeoTitleAliases.compact(value);
   }

   private static String normalizeText(String value) {
      return clean(value).replace('\u00a0', ' ').replaceAll("[\\t\\x0B\\f\\r ]+", " ")
         .replaceAll(" *\\n+ *", "\n").trim();
   }

   private static String firstTrustedImage(String html) {
      Matcher matcher = IMG_TAG_PATTERN.matcher(html == null ? "" : html);
      while (matcher.find()) {
         Map<String, String> attrs = attributes(matcher.group());
         String candidate = normalizeUrl(firstNonBlank(
            attrs.get("src"), attrs.get("data-src"), attrs.get("data-original"), attrs.get("data-url")
         ));
         if (isTrustedBaikeImage(candidate)) return candidate;
      }
      return "";
   }

   private static boolean isTrustedBaikeImage(String value) {
      try {
         URI uri = URI.create(clean(value));
         String host = lower(uri.getHost());
         return "https".equalsIgnoreCase(uri.getScheme())
            && ("bkimg.cdn.bcebos.com".equals(host) || "imgsrc.baidu.com".equals(host));
      } catch (RuntimeException ignored) {
         return false;
      }
   }

   private static String normalizeUrl(String value) {
      String url = clean(value);
      if (url.startsWith("//")) url = "https:" + url;
      return isHttpUrl(url) ? url : "";
   }

   private static boolean isHttpUrl(String value) {
      try {
         URI uri = URI.create(clean(value));
         return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())) && uri.getHost() != null;
      } catch (RuntimeException ignored) { return false; }
   }

   private static String first(Map<String, String> values, String... keys) {
      for (String key : keys) {
         String value = clean(values.get(key));
         if (!value.isBlank()) return value;
      }
      return "";
   }

   private static String firstNonBlank(String... values) {
      for (String value : values) if (value != null && !value.isBlank()) return value.trim();
      return "";
   }

   private static String truncate(String value, int max) {
      String text = clean(value);
      return text.length() <= max ? text : text.substring(0, max).trim() + "…";
   }

   private static String clean(String value) { return value == null ? "" : value.trim(); }
   private static String lower(String value) { return clean(value).toLowerCase(Locale.ROOT); }

   record Page(
      String title, String description, String summary, String imageUrl, String sourceUrl, List<GeoSection> sections
   ) {
      static final Page EMPTY = new Page("", "", "", "", "", List.of());
      Page {
         title = clean(title); description = clean(description); summary = clean(summary);
         imageUrl = clean(imageUrl); sourceUrl = clean(sourceUrl); sections = List.copyOf(sections == null ? List.of() : sections);
      }
      boolean empty() { return title.isBlank() || summary.isBlank(); }
      Page withSourceUrl(String value) {
         String url = clean(value);
         List<GeoSection> updated = sections.stream().map(section -> new GeoSection(
            section.title(), section.text(), section.sourceName(),
            section.sourceUrl().isBlank() ? url : section.sourceUrl(),
            section.sourceLanguage(), section.license(), section.translated()
         )).toList();
         return new Page(title, description, summary, imageUrl, url, updated);
      }
   }
}
