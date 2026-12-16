package com.ruoyi.tianwen.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.ruoyi.common.config.RuoYiConfig;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.config.TianwenAiProperties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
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
 * 赛事 AI 深度拆解、每日盘路早报与语音解说存储服务。
 *
 * <p>采用本地目录 JSON + manifest.json + 内存 mtime 缓存，零改动线上核心推荐表结构，
 * 仅在同一已发布推荐内复用，避免同场不同版本之间串用分析和语音。
 */
@Service
public class TianwenAiAnalysisService {
  private static final Logger log = LoggerFactory.getLogger(TianwenAiAnalysisService.class);
  private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
  private static final DateTimeFormatter ISO_LOCAL = DateTimeFormatter.ISO_LOCAL_DATE_TIME;
  private static final DateTimeFormatter COMPACT_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
  private static final Pattern SAFE_AUDIO_NAME =
      Pattern.compile("^[A-Za-z0-9._-]{1,120}\\.(wav|mp3|ogg|m4a)$", Pattern.CASE_INSENSITIVE);
  private static final Pattern SAFE_KEY_CHAR = Pattern.compile("[^A-Za-z0-9_-]");
  private static final Pattern LOCKED_DIRECTION_LEAK =
      Pattern.compile(
          "(主胜盘|主负盘|客胜盘|主胜|客胜|主负|平局|大球|小球|大分|小分|主让|客让|受让|深盘|浅盘|"
              + "主场胜|客场胜|主队胜|客队胜|主场强|客场强|主队占优|客队占优|倾向主|倾向客|看好主|看好客|利好主|利好客|"
              + "平半|半球|半一|一球|球半|两球|让球[+-]?\\d+(?:\\.\\d+)?|大小[+-]?\\d+(?:\\.\\d+)?|"
              + "[+-]?\\d+(?:\\.\\d+)?球|\\b[+-]?\\d+\\.\\d{1,2}\\b|\\b\\d{1,2}\\s*[-:]\\s*\\d{1,2}\\b|"
              + "home\\s+(?:win|fav|edge|dominan|advant|handicap)|away\\s+(?:win|fav|edge|dominan|advant|handicap)|"
              + "\\b(?:over|under)\\s+\\d|\\bdraw\\b)",
          Pattern.CASE_INSENSITIVE);
  private static final String SAFE_FALLBACK_TEASER_ZH =
      "解锁查看本场推荐方向与盘口。";
  private static final String SAFE_FALLBACK_TEASER_EN =
      "Unlock to see this pick and its line.";
  private static final long MAX_AUDIO_BYTES = 15L * 1024L * 1024L;
  private static final long RELOAD_CHECK_INTERVAL_MS = 5_000L;
  private static final String MANIFEST_FILE = "manifest.json";
  private static final String BRIEFING_FILE = "briefing_latest.json";
  public static final String AUDIO_URL_PREFIX = "/api/h5/ai-audio/";

  private final TianwenAiProperties properties;
  private final ObjectMapper objectMapper;
  private final Object writeLock = new Object();

  private volatile AnalysisSnapshot cachedSnapshot = AnalysisSnapshot.empty();
  private volatile long lastCheckedMs = 0L;

  public TianwenAiAnalysisService(TianwenAiProperties properties, ObjectMapper objectMapper) {
    this.properties = properties;
    this.objectMapper = objectMapper.copy().enable(SerializationFeature.INDENT_OUTPUT);
  }

  public Path resolveAnalysisDir() {
    String configured = trim(properties.getAnalysisDir());
    if (!configured.isEmpty()) {
      return Paths.get(configured).toAbsolutePath().normalize();
    }
    String profile = trim(RuoYiConfig.getProfile());
    boolean isWindows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    boolean windowsDriveOnNonWin = !isWindows && profile.matches("^[A-Za-z]:[/\\\\].*");
    if (!profile.isEmpty() && !windowsDriveOnNonWin) {
      return Paths.get(profile, "ai-analysis").toAbsolutePath().normalize();
    }
    return Paths.get("ai-analysis").toAbsolutePath().normalize();
  }

  public static String normalizeModel(String rawModel) {
    String s = trim(rawModel).toLowerCase(Locale.ROOT);
    if ("nami".equals(s) || "antscore".equals(s) || "ant_score".equals(s) || s.contains("纳米")) {
      return "nami";
    }
    return "jiebao";
  }

  public static String buildEntryKey(String model, String matchId, String recId) {
    String id = trim(recId);
    return id.matches("[1-9][0-9]*") ? normalizeModel(model) + "_r_" + id : "";
  }

  public static String computeRevisionKey(Map<String, Object> row) {
    if (row == null || row.isEmpty()) {
      return "";
    }
    StringBuilder raw = new StringBuilder();
    for (String field :
        List.of(
            "model",
            "match_id",
            "id",
            "stage",
            "market",
            "direction",
            "handicap",
            "odds",
            "recommend_minute",
            "recommendScore",
            "home_red",
            "guest_red",
            "result_status",
            "actualScore")) {
      raw.append(str(row.get(field))).append('|');
    }
    raw.append(str(row.get("sport"))).append('|')
        .append(str(row.get("model_version"))).append('|')
        .append(str(row.get("odds_format"))).append('|')
        .append(str(row.get("rate")));
    return digestKey(raw.toString());
  }

  private static String digestKey(String raw) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-1");
      byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
      StringBuilder hex = new StringBuilder();
      for (int i = 0; i < 8 && i < digest.length; i++) {
        hex.append(String.format("%02x", digest[i]));
      }
      return hex.toString();
    } catch (Exception e) {
      return Integer.toHexString(raw.hashCode());
    }
  }

  public Map<String, Map<String, Object>> getExistingRevisions() {
    AnalysisSnapshot snapshot = currentSnapshot();
    Map<String, Map<String, Object>> out = new LinkedHashMap<>();
    for (Map.Entry<String, Map<String, Object>> e : snapshot.entries.entrySet()) {
      Map<String, Object> meta = e.getValue();
      Map<String, Object> info = new LinkedHashMap<>();
      info.put("revisionKey", str(meta.get("revisionKey")));
      info.put("manualLocked", Boolean.TRUE.equals(meta.get("manualLocked")));
      info.put(
          "hasAudio",
          !trim(str(meta.get("audioFileZh"))).isEmpty()
              || !trim(str(meta.get("audioFileEn"))).isEmpty());
      info.put("updatedAt", str(meta.get("updatedAt")));
      String key = buildEntryKey(str(meta.get("model")), str(meta.get("matchId")), str(meta.get("recommendationId")));
      if (key.isEmpty()) continue;
      if (key.equals(e.getKey())) out.put(key, info);
      else out.putIfAbsent(key, info);
    }
    return out;
  }

  @SuppressWarnings("unchecked")
  public void attachListFlags(Object itemsObj) {
    if (!(itemsObj instanceof List<?> list) || list.isEmpty()) {
      return;
    }
    AnalysisSnapshot snapshot = currentSnapshot();
    if (snapshot.entries.isEmpty()) {
      return;
    }
    for (Object obj : list) {
      if (!(obj instanceof Map<?, ?> rawMap)) {
        continue;
      }
      Map<String, Object> row = (Map<String, Object>) rawMap;
      Map<String, Object> meta = findMeta(snapshot, row);
      if (meta == null) {
        continue;
      }
      row.put("hasAiAnalysis", Boolean.TRUE);
      row.put("aiUpdatedAt", str(meta.get("updatedAt")));
      row.put("aiManualLocked", Boolean.TRUE.equals(meta.get("manualLocked")));
      if (Boolean.TRUE.equals(row.get("locked"))) {
        String teaserZh = sanitizeLockedTeaser(str(meta.get("teaserZh")), false);
        String teaserEn = sanitizeLockedTeaser(str(meta.get("teaserEn")), true);
        if (!teaserZh.isEmpty()) {
          row.put("aiTeaserZh", teaserZh);
        }
        if (!teaserEn.isEmpty()) {
          row.put("aiTeaserEn", teaserEn);
        }
      }
    }
  }

  public Map<String, Object> buildDetailView(Map<String, Object> rawRow, boolean canView) {
    if (rawRow == null || rawRow.isEmpty()) {
      return null;
    }
    String fallbackKey = buildEntryKey(
        str(rawRow.get("model")), str(rawRow.get("match_id")), str(rawRow.get("id")));
    if (fallbackKey.isEmpty()) return null;
    AnalysisSnapshot snapshot = currentSnapshot();
    Map<String, Object> meta = findMeta(snapshot, rawRow);
    if (meta == null) {
      return TianwenQuantAnalysisGenerator.buildDetailView(rawRow, fallbackKey, canView);
    }

    Map<String, Object> full = readEntryFile(snapshot.dir, meta);
    if (full.isEmpty() || !sameRecommendation(full, str(rawRow.get("model")),
            str(rawRow.get("match_id")), str(rawRow.get("id")))) {
      return TianwenQuantAnalysisGenerator.buildDetailView(rawRow, fallbackKey, canView);
    }

    String teaserZh = sanitizeLockedTeaser(str(full.get("teaserZh")), false);
    String teaserEn = sanitizeLockedTeaser(str(full.get("teaserEn")), true);
    String audioFileZh = trim(str(meta.get("audioFileZh")));
    String audioFileEn = trim(str(meta.get("audioFileEn")));

    if (!canView) {
      if (teaserZh.isEmpty() && teaserEn.isEmpty()) {
        return null;
      }
      Map<String, Object> lockedView = new LinkedHashMap<>();
      lockedView.put("available", Boolean.TRUE);
      lockedView.put("locked", Boolean.TRUE);
      lockedView.put("stageTag", str(full.get("stageTag")));
      lockedView.put("teaserZh", teaserZh);
      lockedView.put("teaserEn", teaserEn);
      lockedView.put("hasAudio", !audioFileZh.isEmpty() || !audioFileEn.isEmpty());
      return lockedView;
    }

    Map<String, Object> view = new LinkedHashMap<>();
    view.put("available", Boolean.TRUE);
    view.put("locked", Boolean.FALSE);
    view.put("entryKey", fallbackKey);
    view.put("stageTag", str(full.get("stageTag")));
    view.put("updatedAt", str(full.get("updatedAt")));
    view.put("manualLocked", Boolean.TRUE.equals(meta.get("manualLocked")));
    view.put("teaserZh", teaserZh);
    view.put("teaserEn", teaserEn);
    view.put("headlineZh", str(full.get("headlineZh")));
    view.put("headlineEn", str(full.get("headlineEn")));
    view.put("summaryZh", str(full.get("summaryZh")));
    view.put("summaryEn", str(full.get("summaryEn")));
    view.put("dualModelZh", str(full.get("dualModelZh")));
    view.put("dualModelEn", str(full.get("dualModelEn")));
    view.put("lineFlowZh", str(full.get("lineFlowZh")));
    view.put("lineFlowEn", str(full.get("lineFlowEn")));
    view.put("riskNoteZh", str(full.get("riskNoteZh")));
    view.put("riskNoteEn", str(full.get("riskNoteEn")));
    view.put("postMatchReviewZh", str(full.get("postMatchReviewZh")));
    view.put("postMatchReviewEn", str(full.get("postMatchReviewEn")));
    view.put("tagsZh", toStringList(full.get("tagsZh")));
    view.put("tagsEn", toStringList(full.get("tagsEn")));
    if (!audioFileZh.isEmpty()) {
      view.put("audioUrlZh", AUDIO_URL_PREFIX + audioFileZh);
    }
    if (!audioFileEn.isEmpty()) {
      view.put("audioUrlEn", AUDIO_URL_PREFIX + audioFileEn);
    }
    view.put("hasAudio", !audioFileZh.isEmpty() || !audioFileEn.isEmpty());
    return view;
  }

  public Map<String, Object> buildAdminSummary(Map<String, Object> row) {
    if (row == null || row.isEmpty()) {
      return null;
    }
    AnalysisSnapshot snapshot = currentSnapshot();
    Map<String, Object> meta = findMeta(snapshot, row);
    if (meta == null) {
      return null;
    }
    Map<String, Object> full = readEntryFile(snapshot.dir, meta);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("entryKey", str(meta.get("entryKey")));
    out.put("manualLocked", Boolean.TRUE.equals(meta.get("manualLocked")));
    out.put("updatedAt", str(meta.get("updatedAt")));
    out.put("teaserZh", str(full.get("teaserZh")));
    out.put("teaserEn", str(full.get("teaserEn")));
    out.put("headlineZh", str(full.get("headlineZh")));
    out.put("headlineEn", str(full.get("headlineEn")));
    out.put("summaryZh", str(full.get("summaryZh")));
    out.put("summaryEn", str(full.get("summaryEn")));
    out.put("riskNoteZh", str(full.get("riskNoteZh")));
    out.put("riskNoteEn", str(full.get("riskNoteEn")));
    out.put("postMatchReviewZh", str(full.get("postMatchReviewZh")));
    out.put("postMatchReviewEn", str(full.get("postMatchReviewEn")));
    return out;
  }

  public Map<String, Object> upsertAnalyses(List<Map<String, Object>> items, boolean force) {
    if (items == null || items.isEmpty()) {
      return Map.of("code", 200, "saved", 0, "skipped", 0);
    }
    synchronized (writeLock) {
      Path dir = resolveAnalysisDir();
      Path itemsDir = dir.resolve("items");
      try {
        Files.createDirectories(itemsDir);
      } catch (IOException e) {
        throw new ServiceException("创建 AI 分析目录失败: " + e.getMessage());
      }

      Map<String, Object> manifest = readManifest(dir);
      Map<String, Map<String, Object>> entries = extractEntries(manifest);
      String nowStr = LocalDateTime.now(SHANGHAI_ZONE).format(ISO_LOCAL);

      int saved = 0;
      int skipped = 0;
      for (Map<String, Object> raw : items) {
        if (raw == null || raw.isEmpty()) {
          continue;
        }
        String model = normalizeModel(str(raw.get("model")));
        String matchId = trim(str(raw.get("matchId")));
        String recId = trim(str(raw.get("recommendationId")));
        String entryKey = buildEntryKey(model, matchId, recId);
        if (entryKey.isEmpty()) {
          skipped++;
          continue;
        }

        Map<String, Object> existingMeta = findStored(entries, model, matchId, recId);
        if (!force
            && existingMeta != null
            && Boolean.TRUE.equals(existingMeta.get("manualLocked"))) {
          skipped++;
          continue;
        }

        String fileName = safeKey(entryKey) + ".json";
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("entryKey", entryKey);
        record.put("model", model);
        record.put("matchId", matchId);
        record.put("recommendationId", recId);
        record.put("revisionKey", trim(str(raw.get("revisionKey"))));
        record.put("matchDate", resolveMatchDate(str(raw.get("matchTime")), str(raw.get("matchDate"))));
        record.put("stageTag", trim(str(raw.get("stageTag"))));
        record.put("teaserZh", sanitizeLockedTeaser(str(raw.get("teaserZh")), false));
        record.put("teaserEn", sanitizeLockedTeaser(str(raw.get("teaserEn")), true));
        record.put("headlineZh", trim(str(raw.get("headlineZh"))));
        record.put("headlineEn", trim(str(raw.get("headlineEn"))));
        record.put("summaryZh", trim(str(raw.get("summaryZh"))));
        record.put("summaryEn", trim(str(raw.get("summaryEn"))));
        record.put("dualModelZh", trim(str(raw.get("dualModelZh"))));
        record.put("dualModelEn", trim(str(raw.get("dualModelEn"))));
        record.put("lineFlowZh", trim(str(raw.get("lineFlowZh"))));
        record.put("lineFlowEn", trim(str(raw.get("lineFlowEn"))));
        record.put("riskNoteZh", trim(str(raw.get("riskNoteZh"))));
        record.put("riskNoteEn", trim(str(raw.get("riskNoteEn"))));
        record.put("postMatchReviewZh", trim(str(raw.get("postMatchReviewZh"))));
        record.put("postMatchReviewEn", trim(str(raw.get("postMatchReviewEn"))));
        record.put("tagsZh", toStringList(raw.get("tagsZh")));
        record.put("tagsEn", toStringList(raw.get("tagsEn")));
        record.put("manualLocked", Boolean.FALSE);
        record.put("updatedAt", nowStr);

        Map<String, Object> previous = existingMeta == null ? Map.of() : readEntryFile(dir, existingMeta);
        writeJsonAtomically(itemsDir.resolve(fileName), record);

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("entryKey", entryKey);
        meta.put("fileName", fileName);
        meta.put("model", model);
        meta.put("matchId", matchId);
        meta.put("recommendationId", recId);
        meta.put("revisionKey", record.get("revisionKey"));
        meta.put("matchDate", record.get("matchDate"));
        meta.put("teaserZh", record.get("teaserZh"));
        meta.put("teaserEn", record.get("teaserEn"));
        meta.put("manualLocked", Boolean.FALSE);
        meta.put("updatedAt", nowStr);
        if (existingMeta != null && !previous.isEmpty()
            && sameRecommendation(previous, model, matchId, recId)
            && record.entrySet().stream().allMatch(field -> "updatedAt".equals(field.getKey())
                || Objects.equals(field.getValue(), previous.get(field.getKey())))) {
          String az = trim(str(existingMeta.get("audioFileZh")));
          String ae = trim(str(existingMeta.get("audioFileEn")));
          if (!az.isEmpty()) meta.put("audioFileZh", az);
          if (!ae.isEmpty()) meta.put("audioFileEn", ae);
        }
        entries.put(entryKey, meta);
        saved++;
      }

      manifest.put("updatedAt", nowStr);
      manifest.put("entries", entries);
      writeManifest(dir, manifest);
      refreshSnapshotFrom(dir, manifest);

      Map<String, Object> out = new LinkedHashMap<>();
      out.put("code", 200);
      out.put("saved", saved);
      out.put("skipped", skipped);
      out.put("totalEntries", entries.size());
      out.put("updatedAt", nowStr);
      return out;
    }
  }

  public Map<String, Object> updateManualOverride(
      String model,
      String matchId,
      String recId,
      Map<String, Object> patch,
      String operator) {
    String entryKey = buildEntryKey(model, matchId, recId);
    if (entryKey.isEmpty()) {
      throw new ServiceException("缺少有效的推荐标识");
    }
    synchronized (writeLock) {
      Path dir = resolveAnalysisDir();
      Path itemsDir = dir.resolve("items");
      try {
        Files.createDirectories(itemsDir);
      } catch (IOException e) {
        throw new ServiceException("创建 AI 分析目录失败: " + e.getMessage());
      }

      Map<String, Object> manifest = readManifest(dir);
      Map<String, Map<String, Object>> entries = extractEntries(manifest);
      Map<String, Object> meta = findStored(entries, model, matchId, recId);
      Map<String, Object> record =
          meta != null ? new LinkedHashMap<>(readEntryFile(dir, meta)) : new LinkedHashMap<>();
      if (!sameRecommendation(record, model, matchId, recId)) record.clear();

      String nowStr = LocalDateTime.now(SHANGHAI_ZONE).format(ISO_LOCAL);
      String fileName = safeKey(entryKey) + ".json";
      record.put("entryKey", entryKey);
      record.put("model", normalizeModel(model));
      if (!trim(matchId).isEmpty()) record.put("matchId", trim(matchId));
      if (!trim(recId).isEmpty()) record.put("recommendationId", trim(recId));

      for (String key :
          List.of(
              "stageTag",
              "teaserZh",
              "teaserEn",
              "headlineZh",
              "headlineEn",
              "summaryZh",
              "summaryEn",
              "dualModelZh",
              "dualModelEn",
              "lineFlowZh",
              "lineFlowEn",
              "riskNoteZh",
              "riskNoteEn",
              "postMatchReviewZh",
              "postMatchReviewEn")) {
        if (patch != null && patch.containsKey(key)) {
          String val = trim(str(patch.get(key)));
          if ("teaserZh".equals(key)) {
            val = sanitizeLockedTeaser(val, false);
          } else if ("teaserEn".equals(key)) {
            val = sanitizeLockedTeaser(val, true);
          }
          record.put(key, val);
        }
      }
      record.put("manualLocked", Boolean.TRUE);
      record.put("updatedBy", trim(operator));
      record.put("updatedAt", nowStr);

      writeJsonAtomically(itemsDir.resolve(fileName), record);

      Map<String, Object> nextMeta = meta != null ? new LinkedHashMap<>(meta) : new LinkedHashMap<>();
      nextMeta.remove("audioFileZh");
      nextMeta.remove("audioFileEn");
      nextMeta.put("entryKey", entryKey);
      nextMeta.put("fileName", fileName);
      nextMeta.put("model", record.get("model"));
      nextMeta.put("matchId", str(record.get("matchId")));
      nextMeta.put("recommendationId", str(record.get("recommendationId")));
      nextMeta.put("teaserZh", str(record.get("teaserZh")));
      nextMeta.put("teaserEn", str(record.get("teaserEn")));
      nextMeta.put("manualLocked", Boolean.TRUE);
      nextMeta.put("updatedAt", nowStr);
      entries.put(entryKey, nextMeta);

      manifest.put("updatedAt", nowStr);
      manifest.put("entries", entries);
      writeManifest(dir, manifest);
      refreshSnapshotFrom(dir, manifest);

      Map<String, Object> out = new LinkedHashMap<>();
      out.put("code", 200);
      out.put("msg", "AI 解读已保存");
      out.put("entryKey", entryKey);
      out.put("updatedAt", nowStr);
      return out;
    }
  }

  public Map<String, Object> upsertDailyBriefing(Map<String, Object> payload) {
    if (payload == null || payload.isEmpty()) {
      throw new ServiceException("每日盘路早报内容不能为空");
    }
    synchronized (writeLock) {
      Path dir = resolveAnalysisDir();
      Path dailyDir = dir.resolve("daily");
      try {
        Files.createDirectories(dailyDir);
      } catch (IOException e) {
        throw new ServiceException("创建每日早报目录失败: " + e.getMessage());
      }

      Map<String, Object> manifest = readManifest(dir);
      Map<String, Object> existingBriefing = readBriefingFile(dir);
      String nowStr = LocalDateTime.now(SHANGHAI_ZONE).format(ISO_LOCAL);
      String date = trim(str(payload.get("date")));
      if (date.isEmpty()) {
        date = LocalDate.now(SHANGHAI_ZONE).toString();
      }

      Map<String, Object> briefing = new LinkedHashMap<>();
      briefing.put("date", date);
      briefing.put("updatedAt", nowStr);
      briefing.put("headlineZh", trim(str(payload.get("headlineZh"))));
      briefing.put("headlineEn", trim(str(payload.get("headlineEn"))));
      briefing.put("summaryZh", trim(str(payload.get("summaryZh"))));
      briefing.put("summaryEn", trim(str(payload.get("summaryEn"))));
      briefing.put("sweetSpotZh", trim(str(payload.get("sweetSpotZh"))));
      briefing.put("sweetSpotEn", trim(str(payload.get("sweetSpotEn"))));
      briefing.put("highlightsZh", toStringList(payload.get("highlightsZh")));
      briefing.put("highlightsEn", toStringList(payload.get("highlightsEn")));
      if (!existingBriefing.isEmpty() && briefing.entrySet().stream().allMatch(field ->
          "updatedAt".equals(field.getKey())
              || Objects.equals(field.getValue(), existingBriefing.get(field.getKey())))) {
        String az = trim(str(existingBriefing.get("audioFileZh")));
        String ae = trim(str(existingBriefing.get("audioFileEn")));
        if (!az.isEmpty()) briefing.put("audioFileZh", az);
        if (!ae.isEmpty()) briefing.put("audioFileEn", ae);
      }

      writeJsonAtomically(dailyDir.resolve(BRIEFING_FILE), briefing);
      manifest.put("updatedAt", nowStr);
      manifest.put("dailyBriefingDate", date);
      writeManifest(dir, manifest);
      refreshSnapshotFrom(dir, manifest);

      Map<String, Object> out = new LinkedHashMap<>();
      out.put("code", 200);
      out.put("date", date);
      out.put("updatedAt", nowStr);
      out.put("briefing", toPublicBriefing(briefing));
      return out;
    }
  }

  public Map<String, Object> getPublicDailyBriefing() {
    AnalysisSnapshot snapshot = currentSnapshot();
    String today = LocalDate.now(SHANGHAI_ZONE).toString();
    if (snapshot.briefing == null
        || snapshot.briefing.isEmpty()
        || !today.equals(str(snapshot.briefing.get("date")))
        || (str(snapshot.briefing.get("summaryZh")).isBlank()
            && str(snapshot.briefing.get("summaryEn")).isBlank())) {
      return TianwenQuantAnalysisGenerator.buildDailyBriefing();
    }
    return toPublicBriefing(snapshot.briefing);
  }

  /**
   * 使用免费 Edge 神经网络语音按需合成或读取本地缓存的 6 语种播报音频流。
   *
   * @param text 待朗读文本
   * @param cacheKey 缓存文件前缀键
   * @param lang 目标语种（zh/en/es/ja/ko/pt）
   * @return 合成成功返回音频文件路径；环境未就绪或失败返回 null（交由前端原生语音兜底）
   */
  public Path synthesizeFreeTtsAudio(String text, String cacheKey, String lang) {
    String cleanText = trim(text);
    if (cleanText.isEmpty()) {
      return null;
    }
    String safeLang = normalizeTtsLang(lang);
    String fileName = "tts_" + safeKey(cacheKey) + "_" + digestKey(cleanText) + "_" + safeLang + ".mp3";
    if (!SAFE_AUDIO_NAME.matcher(fileName).matches()) {
      return null;
    }
    Path audioDir = resolveAnalysisDir().resolve("audio").normalize();
    Path target = audioDir.resolve(fileName).normalize();
    if (!target.startsWith(audioDir)) {
      return null;
    }
    if (Files.isRegularFile(target)) {
      try {
        if (Files.size(target) > 512) {
          return target;
        }
      } catch (IOException ignored) {
      }
    }
    String voice =
        switch (safeLang) {
          case "en" -> "en-US-AriaNeural";
          case "es" -> "es-ES-ElviraNeural";
          case "ja" -> "ja-JP-NanamiNeural";
          case "ko" -> "ko-KR-SunHiNeural";
          case "pt" -> "pt-BR-FranciscaNeural";
          default -> "zh-CN-XiaoxiaoNeural";
        };
    if (!ttsSemaphore.tryAcquire()) {
      return null;
    }
    try {
      Files.createDirectories(audioDir);
      Path tmp = audioDir.resolve(fileName + ".tmp.mp3");
      String clipped = cleanText.length() > 600 ? cleanText.substring(0, 600) : cleanText;
      ProcessBuilder pb =
          new ProcessBuilder(
              "python3", "-m", "edge_tts", "--voice", voice, "--text=" + clipped, "--write-media", tmp.toString());
      pb.redirectErrorStream(true);
      Process p = pb.start();
      // 及时排空子进程输出流，防止缓冲区满导致 waitFor 死锁
      try (var in = p.getInputStream()) {
        in.transferTo(java.io.OutputStream.nullOutputStream());
      }
      boolean finished = p.waitFor(12, java.util.concurrent.TimeUnit.SECONDS);
      if (!finished) {
        p.destroyForcibly();
        deleteQuietly(tmp);
        return null;
      }
      if (p.exitValue() == 0 && Files.isRegularFile(tmp) && Files.size(tmp) > 512) {
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        return target;
      }
      deleteQuietly(tmp);
    } catch (Exception ignored) {
    } finally {
      ttsSemaphore.release();
    }
    return null;
  }

  private final java.util.concurrent.Semaphore ttsSemaphore = new java.util.concurrent.Semaphore(2);

  private static String normalizeTtsLang(String raw) {
    String s = trim(raw).toLowerCase(Locale.ROOT);
    if (s.startsWith("en")) return "en";
    if (s.startsWith("es")) return "es";
    if (s.startsWith("ja")) return "ja";
    if (s.startsWith("ko")) return "ko";
    if (s.startsWith("pt")) return "pt";
    return "zh";
  }

  public Map<String, Object> saveAudio(
      String scope,
      String entryKey,
      String date,
      MultipartFile fileZh,
      MultipartFile fileEn) {
    if ((fileZh == null || fileZh.isEmpty()) && (fileEn == null || fileEn.isEmpty())) {
      throw new ServiceException("至少上传一份语音文件");
    }
    String cleanScope = trim(scope).toLowerCase(Locale.ROOT);
    if (!"daily".equals(cleanScope) && !"match".equals(cleanScope)) {
      throw new ServiceException("不支持的语音作用域: " + scope);
    }

    synchronized (writeLock) {
      Path dir = resolveAnalysisDir();
      Path audioDir = dir.resolve("audio");
      try {
        Files.createDirectories(audioDir);
      } catch (IOException e) {
        throw new ServiceException("创建语音目录失败: " + e.getMessage());
      }

      Map<String, Object> manifest = readManifest(dir);
      Map<String, Map<String, Object>> entries = extractEntries(manifest);
      Map<String, Object> meta = entries.get(entryKey);
      String baseKey;
      if ("match".equals(cleanScope)) {
        if (meta == null || trim(entryKey).isEmpty() || !entryKey.equals(
            buildEntryKey(str(meta.get("model")), str(meta.get("matchId")), str(meta.get("recommendationId"))))) {
          throw new ServiceException("单场语音必须绑定对应的推荐记录");
        }
        baseKey = "match_" + entryKey;
      } else {
        baseKey = "daily_" + resolveDatePrefix(date);
      }
      // 文件由公共 CDN 长期缓存。重新上传时保留旧 URL 对应的原始内容。
      baseKey += "_" + UUID.randomUUID();

      String savedZh =
          fileZh != null && !fileZh.isEmpty()
              ? writeAudioFile(audioDir, baseKey + "_zh", fileZh)
              : "";
      String savedEn =
          fileEn != null && !fileEn.isEmpty()
              ? writeAudioFile(audioDir, baseKey + "_en", fileEn)
              : "";

      String nowStr = LocalDateTime.now(SHANGHAI_ZONE).format(ISO_LOCAL);

      if ("daily".equals(cleanScope)) {
        Map<String, Object> briefing = readBriefingFile(dir);
        if (!savedZh.isEmpty()) briefing.put("audioFileZh", savedZh);
        if (!savedEn.isEmpty()) briefing.put("audioFileEn", savedEn);
        briefing.putIfAbsent("date", LocalDate.now(SHANGHAI_ZONE).toString());
        briefing.put("audioUpdatedAt", nowStr);
        Path dailyDir = dir.resolve("daily");
        try {
          Files.createDirectories(dailyDir);
        } catch (IOException e) {
          throw new ServiceException("创建每日早报目录失败: " + e.getMessage());
        }
        writeJsonAtomically(dailyDir.resolve(BRIEFING_FILE), briefing);
      } else {
        if (!savedZh.isEmpty()) meta.put("audioFileZh", savedZh);
        if (!savedEn.isEmpty()) meta.put("audioFileEn", savedEn);
        meta.put("updatedAt", nowStr);
        entries.put(entryKey, meta);
        manifest.put("entries", entries);
      }

      manifest.put("updatedAt", nowStr);
      writeManifest(dir, manifest);
      refreshSnapshotFrom(dir, manifest);

      Map<String, Object> out = new LinkedHashMap<>();
      out.put("code", 200);
      out.put("scope", cleanScope);
      if (!savedZh.isEmpty()) out.put("audioUrlZh", AUDIO_URL_PREFIX + savedZh);
      if (!savedEn.isEmpty()) out.put("audioUrlEn", AUDIO_URL_PREFIX + savedEn);
      return out;
    }
  }

  public Path resolveAudioFile(String fileName) {
    String clean = trim(fileName);
    if (!SAFE_AUDIO_NAME.matcher(clean).matches()) {
      return null;
    }
    Path audioDir = resolveAnalysisDir().resolve("audio").normalize();
    Path target = audioDir.resolve(clean).normalize();
    if (!target.startsWith(audioDir) || !Files.isRegularFile(target)) {
      return null;
    }
    return target;
  }

  public Map<String, Object> pruneExpired(Integer keepDays) {
    int days =
        keepDays != null && keepDays >= 1
            ? keepDays
            : Math.max(1, properties.getAnalysisKeepDays());
    LocalDate cutoff = LocalDate.now(SHANGHAI_ZONE).minusDays(days);
    synchronized (writeLock) {
      Path dir = resolveAnalysisDir();
      Map<String, Object> manifest = readManifest(dir);
      Map<String, Map<String, Object>> entries = extractEntries(manifest);
      int removed = 0;

      Iterator<Map.Entry<String, Map<String, Object>>> it = entries.entrySet().iterator();
      while (it.hasNext()) {
        Map.Entry<String, Map<String, Object>> e = it.next();
        Map<String, Object> meta = e.getValue();
        LocalDate d = parseDateSafe(str(meta.get("matchDate")));
        if (d == null) {
          d = parseDateSafe(str(meta.get("updatedAt")));
        }
        if (d != null && d.isBefore(cutoff)) {
          deleteQuietly(dir.resolve("items").resolve(str(meta.get("fileName"))));
          deleteQuietly(dir.resolve("audio").resolve(str(meta.get("audioFileZh"))));
          deleteQuietly(dir.resolve("audio").resolve(str(meta.get("audioFileEn"))));
          it.remove();
          removed++;
        }
      }

      if (removed > 0) {
        manifest.put("updatedAt", LocalDateTime.now(SHANGHAI_ZONE).format(ISO_LOCAL));
        manifest.put("entries", entries);
        writeManifest(dir, manifest);
        refreshSnapshotFrom(dir, manifest);
      }

      Map<String, Object> out = new LinkedHashMap<>();
      out.put("code", 200);
      out.put("removed", removed);
      out.put("remaining", entries.size());
      out.put("cutoffDate", cutoff.toString());
      return out;
    }
  }

  private Map<String, Object> findMeta(AnalysisSnapshot snapshot, Map<String, Object> row) {
    if (snapshot.entries.isEmpty() || row == null) {
      return null;
    }
    String model = normalizeModel(str(row.get("model")));
    String matchId = trim(str(row.get("match_id")));
    String recId = trim(str(row.get("id")));
    return findStored(snapshot.entries, model, matchId, recId);
  }

  private static Map<String, Object> findStored(
      Map<String, Map<String, Object>> entries, String model, String matchId, String recId) {
    String key = buildEntryKey(model, matchId, recId);
    if (key.isEmpty()) return null;
    Map<String, Object> entry = entries.get(key);
    // 旧清单按比赛编号存储。只有记录内明确绑定当前推荐时才能兼容读取。
    if (entry == null && !trim(matchId).isEmpty()) {
      entry = entries.get(normalizeModel(model) + "_m_" + safeKey(matchId));
    }
    return sameRecommendation(entry, model, matchId, recId) ? entry : null;
  }

  private static boolean sameRecommendation(
      Map<String, Object> stored, String model, String matchId, String recId) {
    if (stored == null || !trim(recId).equals(trim(str(stored.get("recommendationId"))))) return false;
    String storedMatch = trim(str(stored.get("matchId")));
    String storedModel = trim(str(stored.get("model")));
    return (storedModel.isEmpty() || normalizeModel(model).equals(normalizeModel(storedModel)))
        && (storedMatch.isEmpty() || trim(matchId).isEmpty() || storedMatch.equals(trim(matchId)));
  }

  private Map<String, Object> toPublicBriefing(Map<String, Object> briefing) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("available", true);
    out.put("date", str(briefing.get("date")));
    out.put("updatedAt", str(briefing.get("updatedAt")));
    out.put("headlineZh", str(briefing.get("headlineZh")));
    out.put("headlineEn", str(briefing.get("headlineEn")));
    out.put("summaryZh", str(briefing.get("summaryZh")));
    out.put("summaryEn", str(briefing.get("summaryEn")));
    out.put("sweetSpotZh", str(briefing.get("sweetSpotZh")));
    out.put("sweetSpotEn", str(briefing.get("sweetSpotEn")));
    out.put("highlightsZh", toStringList(briefing.get("highlightsZh")));
    out.put("highlightsEn", toStringList(briefing.get("highlightsEn")));
    String audioZh = trim(str(briefing.get("audioFileZh")));
    String audioEn = trim(str(briefing.get("audioFileEn")));
    if (!audioZh.isEmpty()) {
      out.put("audioUrlZh", AUDIO_URL_PREFIX + audioZh);
    }
    if (!audioEn.isEmpty()) {
      out.put("audioUrlEn", AUDIO_URL_PREFIX + audioEn);
    }
    return out;
  }

  private AnalysisSnapshot currentSnapshot() {
    long now = System.currentTimeMillis();
    if (now - lastCheckedMs < RELOAD_CHECK_INTERVAL_MS) {
      return cachedSnapshot;
    }
    lastCheckedMs = now;
    Path dir = resolveAnalysisDir();
    Path manifestPath = dir.resolve(MANIFEST_FILE);
    if (!Files.isRegularFile(manifestPath)) {
      cachedSnapshot = new AnalysisSnapshot(dir, 0L, "", Map.of(), Map.of());
      return cachedSnapshot;
    }
    try {
      long mtime = Files.getLastModifiedTime(manifestPath).toMillis();
      if (cachedSnapshot.dir.equals(dir) && cachedSnapshot.manifestMtimeMs == mtime) {
        return cachedSnapshot;
      }
      Map<String, Object> manifest = readManifest(dir);
      return refreshSnapshotFrom(dir, manifest);
    } catch (Exception e) {
      log.warn("读取 AI 分析清单失败: {}", e.getMessage());
      return cachedSnapshot;
    }
  }

  private AnalysisSnapshot refreshSnapshotFrom(Path dir, Map<String, Object> manifest) {
    long mtime = 0L;
    try {
      Path manifestPath = dir.resolve(MANIFEST_FILE);
      if (Files.isRegularFile(manifestPath)) {
        mtime = Files.getLastModifiedTime(manifestPath).toMillis();
      }
    } catch (IOException ignored) {
    }
    Map<String, Map<String, Object>> entries = extractEntries(manifest);
    Map<String, Object> briefing = readBriefingFile(dir);
    AnalysisSnapshot next =
        new AnalysisSnapshot(
            dir,
            mtime,
            str(manifest.get("updatedAt")),
            Collections.unmodifiableMap(new ConcurrentHashMap<>(entries)),
            Collections.unmodifiableMap(new LinkedHashMap<>(briefing)));
    cachedSnapshot = next;
    lastCheckedMs = System.currentTimeMillis();
    return next;
  }

  private Map<String, Object> readManifest(Path dir) {
    Path manifestPath = dir.resolve(MANIFEST_FILE);
    if (!Files.isRegularFile(manifestPath)) {
      return new LinkedHashMap<>();
    }
    try {
      Map<String, Object> parsed =
          objectMapper.readValue(manifestPath.toFile(), new TypeReference<>() {});
      return parsed != null ? new LinkedHashMap<>(parsed) : new LinkedHashMap<>();
    } catch (Exception e) {
      log.warn("解析 AI 分析 manifest.json 失败: {}", e.getMessage());
      return new LinkedHashMap<>();
    }
  }

  private Map<String, Object> readBriefingFile(Path dir) {
    Path path = dir.resolve("daily").resolve(BRIEFING_FILE);
    if (!Files.isRegularFile(path)) {
      return new LinkedHashMap<>();
    }
    try {
      Map<String, Object> parsed = objectMapper.readValue(path.toFile(), new TypeReference<>() {});
      return parsed != null ? new LinkedHashMap<>(parsed) : new LinkedHashMap<>();
    } catch (Exception e) {
      return new LinkedHashMap<>();
    }
  }

  private Map<String, Object> readEntryFile(Path dir, Map<String, Object> meta) {
    String fileName = trim(str(meta.get("fileName")));
    if (fileName.isEmpty()) {
      return Map.of();
    }
    Path itemsDir = dir.resolve("items").normalize();
    Path path = itemsDir.resolve(fileName).normalize();
    if (!path.startsWith(itemsDir) || !Files.isRegularFile(path)) {
      return Map.of();
    }
    try {
      Map<String, Object> parsed = objectMapper.readValue(path.toFile(), new TypeReference<>() {});
      return parsed != null ? parsed : Map.of();
    } catch (Exception e) {
      return Map.of();
    }
  }

  @SuppressWarnings("unchecked")
  private Map<String, Map<String, Object>> extractEntries(Map<String, Object> manifest) {
    Object raw = manifest.get("entries");
    if (!(raw instanceof Map<?, ?> map)) {
      return new LinkedHashMap<>();
    }
    Map<String, Map<String, Object>> out = new LinkedHashMap<>();
    for (Map.Entry<?, ?> e : map.entrySet()) {
      if (e.getKey() == null || !(e.getValue() instanceof Map<?, ?> v)) {
        continue;
      }
      Map<String, Object> copy = new LinkedHashMap<>();
      v.forEach((k, val) -> copy.put(String.valueOf(k), val));
      out.put(String.valueOf(e.getKey()), copy);
    }
    return out;
  }

  private void writeManifest(Path dir, Map<String, Object> manifest) {
    writeJsonAtomically(dir.resolve(MANIFEST_FILE), manifest);
  }

  private void writeJsonAtomically(Path target, Object payload) {
    try {
      Files.createDirectories(target.getParent());
      Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
      objectMapper.writeValue(tmp.toFile(), payload);
      Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } catch (IOException e) {
      try {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        objectMapper.writeValue(tmp.toFile(), payload);
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
      } catch (IOException inner) {
        throw new ServiceException("写入 AI 分析缓存失败: " + inner.getMessage());
      }
    }
  }

  private String writeAudioFile(Path audioDir, String baseName, MultipartFile file) {
    if (file.getSize() > MAX_AUDIO_BYTES) {
      throw new ServiceException("语音文件大小不能超过 15MB");
    }
    String ext = resolveAudioExtension(file.getOriginalFilename(), file.getContentType());
    String fileName = baseName + "." + ext;
    if (!SAFE_AUDIO_NAME.matcher(fileName).matches()) {
      throw new ServiceException("语音文件名非法: " + fileName);
    }
    Path target = audioDir.resolve(fileName).normalize();
    if (!target.startsWith(audioDir)) {
      throw new ServiceException("非法语音文件路径");
    }
    try {
      Path tmp = audioDir.resolve(fileName + ".tmp");
      Files.write(tmp, file.getBytes());
      Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } catch (IOException e) {
      try {
        Files.write(target, file.getBytes());
      } catch (IOException inner) {
        throw new ServiceException("保存语音文件失败: " + inner.getMessage());
      }
    }
    return fileName;
  }

  private static String resolveAudioExtension(String originalName, String contentType) {
    String name = trim(originalName).toLowerCase(Locale.ROOT);
    if (name.endsWith(".mp3")) return "mp3";
    if (name.endsWith(".ogg")) return "ogg";
    if (name.endsWith(".m4a")) return "m4a";
    if (name.endsWith(".wav")) return "wav";
    String ct = trim(contentType).toLowerCase(Locale.ROOT);
    if (ct.contains("mpeg") || ct.contains("mp3")) return "mp3";
    if (ct.contains("ogg")) return "ogg";
    if (ct.contains("mp4") || ct.contains("m4a")) return "m4a";
    return "wav";
  }

  private static String sanitizeLockedTeaser(String raw, boolean isEn) {
    String clean = trim(raw);
    if (clean.isEmpty()) {
      return "";
    }
    if (LOCKED_DIRECTION_LEAK.matcher(clean).find()) {
      return isEn ? SAFE_FALLBACK_TEASER_EN : SAFE_FALLBACK_TEASER_ZH;
    }
    return clean;
  }

  private static List<String> toStringList(Object raw) {
    if (!(raw instanceof List<?> list)) {
      return List.of();
    }
    List<String> out = new ArrayList<>();
    for (Object item : list) {
      String s = trim(str(item));
      if (!s.isEmpty()) {
        out.add(s);
      }
    }
    return out;
  }

  private static String resolveDatePrefix(String rawDate) {
    String clean = trim(rawDate).replace("-", "");
    if (clean.matches("^\\d{8}$")) {
      return clean;
    }
    return LocalDate.now(SHANGHAI_ZONE).format(COMPACT_DATE);
  }

  private static String resolveMatchDate(String matchTime, String matchDate) {
    String d = trim(matchDate);
    if (d.length() >= 10) {
      return d.substring(0, 10);
    }
    String mt = trim(matchTime);
    if (mt.length() >= 10) {
      return mt.substring(0, 10);
    }
    return LocalDate.now(SHANGHAI_ZONE).toString();
  }

  private static LocalDate parseDateSafe(String raw) {
    String s = trim(raw);
    if (s.length() < 10) {
      return null;
    }
    try {
      return LocalDate.parse(s.substring(0, 10));
    } catch (Exception e) {
      return null;
    }
  }

  private static void deleteQuietly(Path path) {
    if (path == null) return;
    try {
      Files.deleteIfExists(path);
    } catch (IOException ignored) {
    }
  }

  private static String safeKey(String raw) {
    return SAFE_KEY_CHAR.matcher(trim(raw)).replaceAll("_");
  }

  private static String str(Object v) {
    return v == null ? "" : String.valueOf(v);
  }

  private static String trim(String v) {
    return v == null ? "" : v.trim();
  }

  private static final class AnalysisSnapshot {
    final Path dir;
    final long manifestMtimeMs;
    final String updatedAt;
    final Map<String, Map<String, Object>> entries;
    final Map<String, Object> briefing;

    AnalysisSnapshot(
        Path dir,
        long manifestMtimeMs,
        String updatedAt,
        Map<String, Map<String, Object>> entries,
        Map<String, Object> briefing) {
      this.dir = dir;
      this.manifestMtimeMs = manifestMtimeMs;
      this.updatedAt = updatedAt;
      this.entries = entries;
      this.briefing = briefing;
    }

    static AnalysisSnapshot empty() {
      return new AnalysisSnapshot(Paths.get(""), 0L, "", Map.of(), Map.of());
    }
  }
}
