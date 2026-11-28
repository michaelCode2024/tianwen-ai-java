package com.ruoyi.tianwen.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.ruoyi.common.config.RuoYiConfig;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.config.TianwenAiProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * 每日焦点赛事轮播海报存储与映射服务。
 *
 * <p>采用本地目录 + manifest.json + 内存 mtime 缓存，避免为轮播海报引入额外数据库迁移与首页查询耗时；
 * 既支持通过管理员密钥走 HTTP 上传，也支持直接同步目录文件并自动热加载。
 */
@Service
public class TianwenHeroPosterService {
  private static final Logger log = LoggerFactory.getLogger(TianwenHeroPosterService.class);
  private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
  private static final DateTimeFormatter ISO_LOCAL = DateTimeFormatter.ISO_LOCAL_DATE_TIME;
  private static final DateTimeFormatter COMPACT_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
  private static final Pattern SAFE_FILE_NAME =
      Pattern.compile("^[A-Za-z0-9._-]{1,120}\\.(webp|png|jpg|jpeg)$", Pattern.CASE_INSENSITIVE);
  private static final Pattern SAFE_KEY_CHAR = Pattern.compile("[^A-Za-z0-9_-]");
  private static final long MAX_IMAGE_BYTES = 5L * 1024L * 1024L;
  private static final long RELOAD_CHECK_INTERVAL_MS = 5_000L;
  private static final String MANIFEST_FILE = "manifest.json";
  public static final String URL_PREFIX = "/api/h5/hero-posters/";

  private final TianwenAiProperties properties;
  private final ObjectMapper objectMapper;
  private final Object writeLock = new Object();

  private volatile ManifestSnapshot cachedSnapshot = ManifestSnapshot.empty();
  private volatile long lastCheckedMs = 0L;

  public TianwenHeroPosterService(TianwenAiProperties properties, ObjectMapper objectMapper) {
    this.properties = properties;
    this.objectMapper = objectMapper.copy().enable(SerializationFeature.INDENT_OUTPUT);
  }

  public Path resolvePosterDir() {
    String configured = trim(properties.getPosterDir());
    if (!configured.isEmpty()) {
      return Paths.get(configured).toAbsolutePath().normalize();
    }
    String profile = trim(RuoYiConfig.getProfile());
    boolean isWindows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    boolean windowsDriveOnNonWin = !isWindows && profile.matches("^[A-Za-z]:[/\\\\].*");
    if (!profile.isEmpty() && !windowsDriveOnNonWin) {
      return Paths.get(profile, "hero-posters").toAbsolutePath().normalize();
    }
    return Paths.get("hero-posters").toAbsolutePath().normalize();
  }

  /** 为首页推荐列表附加对应的每日赛事海报地址（按 recId -> matchId -> 主客队+日期 匹配）。 */
  @SuppressWarnings("unchecked")
  public void attachPosters(Object itemsObj) {
    if (!(itemsObj instanceof List<?> list) || list.isEmpty()) {
      return;
    }
    ManifestSnapshot snapshot = currentSnapshot();
    if (snapshot.entries.isEmpty()) {
      return;
    }

    for (Object obj : list) {
      if (!(obj instanceof Map<?, ?> rawMap)) {
        continue;
      }
      Map<String, Object> row = (Map<String, Object>) rawMap;
      Map<String, Object> matched = findMatchingEntry(snapshot, row);
      if (matched == null) {
        continue;
      }
      String fileZh = trim(str(matched.get("fileZh")));
      String fileEn = trim(str(matched.get("fileEn")));
      if (fileZh.isEmpty() && fileEn.isEmpty()) {
        continue;
      }
      String urlZh = fileZh.isEmpty() ? URL_PREFIX + fileEn : URL_PREFIX + fileZh;
      String urlEn = fileEn.isEmpty() ? urlZh : URL_PREFIX + fileEn;
      row.put("poster_url", urlZh);
      row.put("poster_url_en", urlEn);
      row.put("poster_source", trim(str(matched.get("source"))));
      row.put("poster_date", trim(str(matched.get("date"))));
    }
  }

  public String getUpdatedAt() {
    return currentSnapshot().updatedAt;
  }

  public Map<String, Object> listActivePosters() {
    ManifestSnapshot snapshot = currentSnapshot();
    List<Map<String, Object>> items = new ArrayList<>();
    for (Map<String, Object> entry : snapshot.entries.values()) {
      Map<String, Object> copy = new LinkedHashMap<>(entry);
      String fileZh = trim(str(entry.get("fileZh")));
      String fileEn = trim(str(entry.get("fileEn")));
      copy.put("posterUrl", fileZh.isEmpty() ? "" : URL_PREFIX + fileZh);
      copy.put("posterUrlEn", fileEn.isEmpty() ? (fileZh.isEmpty() ? "" : URL_PREFIX + fileZh) : URL_PREFIX + fileEn);
      items.add(copy);
    }
    items.sort(
        Comparator.<Map<String, Object>, String>comparing(m -> str(m.get("createdAt"))).reversed());

    Map<String, Object> out = new LinkedHashMap<>();
    out.put("code", 200);
    out.put("updatedAt", snapshot.updatedAt);
    out.put("count", items.size());
    out.put("items", items);
    return out;
  }

  public Path resolvePosterFile(String fileName) {
    String clean = trim(fileName);
    if (clean.isEmpty() || !SAFE_FILE_NAME.matcher(clean).matches()) {
      return null;
    }
    Path base = resolvePosterDir();
    Path target = base.resolve(clean).normalize();
    if (!target.startsWith(base) || !Files.isRegularFile(target)) {
      return null;
    }
    return target;
  }

  public Map<String, Object> savePoster(
      MultipartFile fileZh,
      MultipartFile fileEn,
      String matchId,
      String recommendationId,
      String sport,
      String leagueName,
      String homeTeam,
      String guestTeam,
      String matchTime,
      Double rate,
      String source,
      String date) {
    if (fileZh == null || fileZh.isEmpty()) {
      throw new ServiceException("请上传中文海报图片 fileZh");
    }
    String normMatchId = trim(matchId);
    String normRecId = trim(recommendationId);
    if (normMatchId.isEmpty() && normRecId.isEmpty()) {
      throw new ServiceException("matchId 与 recommendationId 不能同时为空");
    }

    String posterDate = normalizeDate(date, matchTime);
    String entryKey = !normMatchId.isEmpty() ? "match_" + normMatchId : "rec_" + normRecId;

    Path dir = resolvePosterDir();
    synchronized (writeLock) {
      try {
        Files.createDirectories(dir);
        String savedZh = storeImageFile(dir, fileZh, posterDate, entryKey, "zh");
        String savedEn =
            (fileEn != null && !fileEn.isEmpty())
                ? storeImageFile(dir, fileEn, posterDate, entryKey, "en")
                : "";

        Map<String, Map<String, Object>> entries = loadManifestEntriesFromDisk(dir);
        String nowIso = LocalDateTime.now(SHANGHAI_ZONE).format(ISO_LOCAL);

        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("entryKey", entryKey);
        entry.put("matchId", normMatchId);
        entry.put("recommendationId", normRecId);
        entry.put("sport", trim(sport).isEmpty() ? "football" : trim(sport).toLowerCase(Locale.ROOT));
        entry.put("leagueName", trim(leagueName));
        entry.put("homeTeam", trim(homeTeam));
        entry.put("guestTeam", trim(guestTeam));
        entry.put("matchTime", trim(matchTime));
        entry.put("rate", rate);
        entry.put("date", posterDate);
        entry.put("pairKey", buildPairKey(homeTeam, guestTeam, posterDate));
        entry.put("fileZh", savedZh);
        entry.put("fileEn", savedEn);
        entry.put("source", trim(source).isEmpty() ? "ai_poster" : trim(source));
        entry.put("createdAt", nowIso);

        entries.put(entryKey, entry);

        int keepDays = Math.max(1, properties.getPosterKeepDays());
        int pruned = pruneEntriesAndFilesLocked(dir, entries, keepDays);
        writeManifestLocked(dir, entries, nowIso);
        rebuildCacheLocked(dir, entries, nowIso);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", "海报上传成功");
        out.put("entryKey", entryKey);
        out.put("posterUrl", URL_PREFIX + savedZh);
        out.put("posterUrlEn", savedEn.isEmpty() ? URL_PREFIX + savedZh : URL_PREFIX + savedEn);
        out.put("prunedCount", pruned);
        out.put("entry", entry);
        return out;
      } catch (ServiceException e) {
        throw e;
      } catch (Exception e) {
        log.error("保存每日赛事海报失败 entryKey={}", entryKey, e);
        throw new ServiceException("保存海报失败: " + e.getMessage());
      }
    }
  }

  public Map<String, Object> pruneExpired(Integer overrideKeepDays) {
    int keepDays =
        overrideKeepDays != null && overrideKeepDays > 0
            ? overrideKeepDays
            : Math.max(1, properties.getPosterKeepDays());
    Path dir = resolvePosterDir();
    synchronized (writeLock) {
      try {
        if (!Files.isDirectory(dir)) {
          return Map.of("code", 200, "prunedCount", 0, "remainingCount", 0);
        }
        Map<String, Map<String, Object>> entries = loadManifestEntriesFromDisk(dir);
        int pruned = pruneEntriesAndFilesLocked(dir, entries, keepDays);
        String nowIso = LocalDateTime.now(SHANGHAI_ZONE).format(ISO_LOCAL);
        writeManifestLocked(dir, entries, nowIso);
        rebuildCacheLocked(dir, entries, nowIso);
        return Map.of("code", 200, "prunedCount", pruned, "remainingCount", entries.size());
      } catch (Exception e) {
        log.error("清理过期海报失败", e);
        throw new ServiceException("清理过期海报失败: " + e.getMessage());
      }
    }
  }

  private Map<String, Object> findMatchingEntry(
      ManifestSnapshot snapshot, Map<String, Object> row) {
    String recId = trim(str(row.get("id")));
    if (!recId.isEmpty()) {
      Map<String, Object> byRec = snapshot.byRecId.get(recId);
      if (byRec != null) return byRec;
    }
    String matchId = trim(str(row.get("match_id")));
    if (!matchId.isEmpty()) {
      Map<String, Object> byMatch = snapshot.byMatchId.get(matchId);
      if (byMatch != null) return byMatch;
    }
    String pairKey =
        buildPairKey(
            str(row.get("home_team")),
            str(row.get("guest_team")),
            extractDatePrefix(str(row.get("match_time"))));
    if (!pairKey.isEmpty()) {
      return snapshot.byPairKey.get(pairKey);
    }
    return null;
  }

  private ManifestSnapshot currentSnapshot() {
    long now = System.currentTimeMillis();
    if (now - lastCheckedMs < RELOAD_CHECK_INTERVAL_MS) {
      return cachedSnapshot;
    }
    lastCheckedMs = now;
    Path dir = resolvePosterDir();
    Path manifest = dir.resolve(MANIFEST_FILE);
    if (!Files.isRegularFile(manifest)) {
      if (!cachedSnapshot.entries.isEmpty()) {
        cachedSnapshot = ManifestSnapshot.empty();
      }
      return cachedSnapshot;
    }
    try {
      long mtime = Files.getLastModifiedTime(manifest).toMillis();
      if (mtime == cachedSnapshot.manifestMtime) {
        return cachedSnapshot;
      }
      synchronized (writeLock) {
        long latestMtime = Files.getLastModifiedTime(manifest).toMillis();
        if (latestMtime == cachedSnapshot.manifestMtime) {
          return cachedSnapshot;
        }
        Map<String, Object> doc =
            objectMapper.readValue(manifest.toFile(), new TypeReference<Map<String, Object>>() {});
        String updatedAt = trim(str(doc.get("updatedAt")));
        Map<String, Map<String, Object>> entries = extractEntries(doc);
        cachedSnapshot = buildSnapshot(dir, entries, updatedAt, latestMtime);
        return cachedSnapshot;
      }
    } catch (Exception e) {
      log.warn("读取 hero-posters manifest.json 失败: {}", e.getMessage());
      return cachedSnapshot;
    }
  }

  private String storeImageFile(
      Path dir, MultipartFile file, String posterDate, String entryKey, String lang)
      throws IOException {
    byte[] bytes = file.getBytes();
    if (bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) {
      throw new ServiceException("海报图片大小须在 1B ~ 5MB 之间");
    }
    String ext = detectImageExt(bytes, file.getOriginalFilename());
    if (ext == null) {
      throw new ServiceException("仅支持 WebP / PNG / JPG 格式海报图片");
    }
    String safeKey = SAFE_KEY_CHAR.matcher(entryKey).replaceAll("_");
    if (safeKey.length() > 48) {
      safeKey = safeKey.substring(0, 48);
    }
    String compactDate = posterDate.replace("-", "");
    String hash = shortSha256(bytes);
    String fileName = compactDate + "_" + safeKey + "_" + lang + "_" + hash + "." + ext;
    Path target = dir.resolve(fileName).normalize();
    if (!target.startsWith(dir)) {
      throw new ServiceException("非法文件路径");
    }
    Path tmp = dir.resolve(fileName + ".tmp");
    Files.write(tmp, bytes);
    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
    return fileName;
  }

  private static String detectImageExt(byte[] b, String originalName) {
    if (b.length >= 12
        && b[0] == 'R'
        && b[1] == 'I'
        && b[2] == 'F'
        && b[3] == 'F'
        && b[8] == 'W'
        && b[9] == 'E'
        && b[10] == 'B'
        && b[11] == 'P') {
      return "webp";
    }
    if (b.length >= 8
        && (b[0] & 0xFF) == 0x89
        && b[1] == 'P'
        && b[2] == 'N'
        && b[3] == 'G') {
      return "png";
    }
    if (b.length >= 3
        && (b[0] & 0xFF) == 0xFF
        && (b[1] & 0xFF) == 0xD8
        && (b[2] & 0xFF) == 0xFF) {
      return "jpg";
    }
    String lower = trim(originalName).toLowerCase(Locale.ROOT);
    if (lower.endsWith(".webp")) return "webp";
    if (lower.endsWith(".png")) return "png";
    if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "jpg";
    return null;
  }

  private int pruneEntriesAndFilesLocked(
      Path dir, Map<String, Map<String, Object>> entries, int keepDays) {
    LocalDate cutoff = LocalDate.now(SHANGHAI_ZONE).minusDays(keepDays);
    int removed = 0;
    Iterator<Map.Entry<String, Map<String, Object>>> it = entries.entrySet().iterator();
    while (it.hasNext()) {
      Map<String, Object> e = it.next().getValue();
      String d = trim(str(e.get("date")));
      try {
        if (!d.isEmpty() && LocalDate.parse(d).isBefore(cutoff)) {
          it.remove();
          removed++;
        }
      } catch (Exception ignored) {
        // 日期格式异常时保留条目，避免误删
      }
    }

    Set<String> referenced = new HashSet<>();
    for (Map<String, Object> e : entries.values()) {
      String zh = trim(str(e.get("fileZh")));
      String en = trim(str(e.get("fileEn")));
      if (!zh.isEmpty()) referenced.add(zh);
      if (!en.isEmpty()) referenced.add(en);
    }

    Instant fileCutoff = Instant.now().minusSeconds(Math.max(1L, keepDays) * 86400L);
    try (var stream = Files.list(dir)) {
      for (Path p : stream.toList()) {
        if (!Files.isRegularFile(p)) continue;
        String name = p.getFileName().toString();
        if (MANIFEST_FILE.equals(name) || name.endsWith(".tmp")) continue;
        if (referenced.contains(name)) continue;
        if (!SAFE_FILE_NAME.matcher(name).matches()) continue;
        try {
          Instant mtime = Files.getLastModifiedTime(p).toInstant();
          if (mtime.isBefore(fileCutoff)) {
            Files.deleteIfExists(p);
            removed++;
          }
        } catch (IOException ignored) {
        }
      }
    } catch (IOException ignored) {
    }
    return removed;
  }

  private Map<String, Map<String, Object>> loadManifestEntriesFromDisk(Path dir) {
    Path manifest = dir.resolve(MANIFEST_FILE);
    if (!Files.isRegularFile(manifest)) {
      return new LinkedHashMap<>();
    }
    try {
      Map<String, Object> doc =
          objectMapper.readValue(manifest.toFile(), new TypeReference<Map<String, Object>>() {});
      return extractEntries(doc);
    } catch (Exception e) {
      log.warn("加载旧 manifest.json 失败，将重新初始化: {}", e.getMessage());
      return new LinkedHashMap<>();
    }
  }

  @SuppressWarnings("unchecked")
  private Map<String, Map<String, Object>> extractEntries(Map<String, Object> doc) {
    Map<String, Map<String, Object>> result = new LinkedHashMap<>();
    if (doc == null) return result;
    Object raw = doc.get("entries");
    if (raw instanceof Map<?, ?> map) {
      for (Map.Entry<?, ?> kv : map.entrySet()) {
        if (kv.getKey() != null && kv.getValue() instanceof Map<?, ?> val) {
          Map<String, Object> copy = new LinkedHashMap<>();
          for (Map.Entry<?, ?> iv : val.entrySet()) {
            if (iv.getKey() != null) {
              copy.put(String.valueOf(iv.getKey()), iv.getValue());
            }
          }
          result.put(String.valueOf(kv.getKey()), copy);
        }
      }
    }
    return result;
  }

  private void writeManifestLocked(
      Path dir, Map<String, Map<String, Object>> entries, String updatedAt) throws IOException {
    Map<String, Object> doc = new LinkedHashMap<>();
    doc.put("updatedAt", updatedAt);
    doc.put("entries", entries);
    Path manifest = dir.resolve(MANIFEST_FILE);
    Path tmp = dir.resolve(MANIFEST_FILE + ".tmp");
    byte[] payload = objectMapper.writeValueAsBytes(doc);
    Files.write(tmp, payload);
    Files.move(tmp, manifest, StandardCopyOption.REPLACE_EXISTING);
  }

  private void rebuildCacheLocked(
      Path dir, Map<String, Map<String, Object>> entries, String updatedAt) throws IOException {
    Path manifest = dir.resolve(MANIFEST_FILE);
    long mtime = Files.isRegularFile(manifest) ? Files.getLastModifiedTime(manifest).toMillis() : 0L;
    cachedSnapshot = buildSnapshot(dir, entries, updatedAt, mtime);
    lastCheckedMs = System.currentTimeMillis();
  }

  private ManifestSnapshot buildSnapshot(
      Path dir, Map<String, Map<String, Object>> entries, String updatedAt, long mtime) {
    Map<String, Map<String, Object>> validEntries = new LinkedHashMap<>();
    Map<String, Map<String, Object>> byMatchId = new ConcurrentHashMap<>();
    Map<String, Map<String, Object>> byRecId = new ConcurrentHashMap<>();
    Map<String, Map<String, Object>> byPairKey = new ConcurrentHashMap<>();

    for (Map.Entry<String, Map<String, Object>> kv : entries.entrySet()) {
      Map<String, Object> e = kv.getValue();
      String fileZh = trim(str(e.get("fileZh")));
      String fileEn = trim(str(e.get("fileEn")));
      boolean zhExists = !fileZh.isEmpty() && Files.isRegularFile(dir.resolve(fileZh));
      boolean enExists = !fileEn.isEmpty() && Files.isRegularFile(dir.resolve(fileEn));
      if (!zhExists && !enExists) {
        continue;
      }
      Map<String, Object> clean = new LinkedHashMap<>(e);
      if (!zhExists) clean.put("fileZh", "");
      if (!enExists) clean.put("fileEn", "");
      validEntries.put(kv.getKey(), clean);

      String mId = trim(str(clean.get("matchId")));
      if (!mId.isEmpty()) byMatchId.put(mId, clean);
      String rId = trim(str(clean.get("recommendationId")));
      if (!rId.isEmpty()) byRecId.put(rId, clean);
      String pKey = trim(str(clean.get("pairKey")));
      if (pKey.isEmpty()) {
        pKey = buildPairKey(str(clean.get("homeTeam")), str(clean.get("guestTeam")), str(clean.get("date")));
      }
      if (!pKey.isEmpty()) byPairKey.put(pKey, clean);
    }

    return new ManifestSnapshot(validEntries, byMatchId, byRecId, byPairKey, updatedAt, mtime);
  }

  private static String normalizeDate(String date, String matchTime) {
    String d = extractDatePrefix(date);
    if (!d.isEmpty()) return d;
    d = extractDatePrefix(matchTime);
    if (!d.isEmpty()) return d;
    return LocalDate.now(SHANGHAI_ZONE).toString();
  }

  private static String extractDatePrefix(String raw) {
    String s = trim(raw);
    if (s.length() >= 10 && s.charAt(4) == '-' && s.charAt(7) == '-') {
      return s.substring(0, 10);
    }
    return "";
  }

  private static String buildPairKey(String homeTeam, String guestTeam, String date) {
    String h = normalizeTeamName(homeTeam);
    String a = normalizeTeamName(guestTeam);
    String d = extractDatePrefix(date);
    if (h.isEmpty() || a.isEmpty() || d.isEmpty()) {
      return "";
    }
    return d + "|" + h + "|" + a;
  }

  private static String normalizeTeamName(String name) {
    return trim(name)
        .toLowerCase(Locale.ROOT)
        .replace("(主)", "")
        .replace("（主）", "")
        .replaceAll("[\\s\\p{Punct}]+", "");
  }

  private static String shortSha256(byte[] data) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      byte[] digest = md.digest(data);
      StringBuilder sb = new StringBuilder(10);
      for (int i = 0; i < 5; i++) {
        sb.append(String.format("%02x", digest[i]));
      }
      return sb.toString();
    } catch (Exception e) {
      return COMPACT_DATE.format(LocalDate.now(SHANGHAI_ZONE));
    }
  }

  private static String trim(String v) {
    return v == null ? "" : v.trim();
  }

  private static String str(Object v) {
    return v == null ? "" : String.valueOf(v);
  }

  private record ManifestSnapshot(
      Map<String, Map<String, Object>> entries,
      Map<String, Map<String, Object>> byMatchId,
      Map<String, Map<String, Object>> byRecId,
      Map<String, Map<String, Object>> byPairKey,
      String updatedAt,
      long manifestMtime) {
    static ManifestSnapshot empty() {
      return new ManifestSnapshot(
          Collections.emptyMap(),
          Collections.emptyMap(),
          Collections.emptyMap(),
          Collections.emptyMap(),
          "",
          -1L);
    }
  }
}
