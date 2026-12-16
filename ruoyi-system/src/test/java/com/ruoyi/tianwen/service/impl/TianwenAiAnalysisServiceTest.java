package com.ruoyi.tianwen.service.impl;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.config.TianwenAiProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

class TianwenAiAnalysisServiceTest {
  @TempDir Path directory;
  private final ObjectMapper mapper = new ObjectMapper();

  private TianwenAiAnalysisService service() {
    var props = new TianwenAiProperties();
    props.setAnalysisDir(directory.toString());
    return new TianwenAiAnalysisService(props, mapper);
  }

  private Map<String, Object> row(long id) {
    return new LinkedHashMap<>(Map.of("id", id, "match_id", "123", "model", "nami",
        "market", "让分", "direction", "客胜", "handicap", -4.5, "odds", 1.93, "sport", "basketball"));
  }

  @Test
  void decimalOddsFollowDeclaredUnitsAndLegacyConventions() {
    var game = row(7);
    var service = service();
    var view = service.buildDetailView(game, true);
    String summary = view.get("summaryZh").toString();
    assertTrue(summary.contains("1.93"));
    assertTrue(summary.contains("51.8%"));
    assertTrue(summary.contains("+4.5"));
    assertTrue(summary.contains("评分 —"));
    assertFalse(view.toString().contains("双模型"));
    assertTrue(view.get("audioUrlZh").toString().contains("id=7&"));
    game.put("odds_format", "hong_kong");
    game.put("odds", 0.93);
    assertEquals(1.93, TianwenQuantAnalysisGenerator.decimalOdds(game), 1e-9);
    game.remove("odds_format");
    assertNull(TianwenQuantAnalysisGenerator.decimalOdds(game));
    game.put("sport", "football");
    game.put("market", "大小球");
    assertEquals(1.93, TianwenQuantAnalysisGenerator.decimalOdds(game), 1e-9);
    game.put("market", "欧赔");
    game.put("odds", 20);
    assertTrue(service.buildDetailView(game, true).get("summaryZh").toString().contains("5.0%"));
    game.put("market", "亚盘");
    game.put("odds_format", "decimal");
    assertEquals(20.0, TianwenQuantAnalysisGenerator.decimalOdds(game));
    game.put("odds_format", "unsupported");
    assertNull(TianwenQuantAnalysisGenerator.decimalOdds(game));
    game.remove("odds");
    String missing = service.buildDetailView(game, true).get("summaryZh").toString();
    assertTrue(missing.contains("十进制赔率 —"));
    assertTrue(missing.contains("隐含概率 —"));
    assertFalse(service.buildDetailView(game, false).containsKey("summaryZh"));
  }

  @Test
  void fiveDistinctResultsInEveryLanguage() {
    var game = row(1);
    var service = service();
    List<String> zh = List.of("", "全赢", "全输", "走水", "半赢", "半输");
    List<String> en = List.of("", "Win", "Loss", "Push", "Half win", "Half loss");
    for (String lang : List.of("es", "ja", "ko", "pt")) {
      var labels = new HashSet<>();
      for (int i = 0; i <= 5; i++) {
        game.put("result_status", i);
        var view = service.buildDetailView(game, true);
        assertTrue(view.get("postMatchReviewZh").toString().endsWith(zh.get(i)));
        assertTrue(view.get("postMatchReviewEn").toString().endsWith(en.get(i)));
        var block = (Map<?, ?>) ((Map<?, ?>) view.get("i18n")).get(lang);
        assertEquals("", block.get("dualModel"));
        assertTrue(labels.add(block.get("postMatchReview")));
      }
    }
  }

  @Test
  void briefingRequiresRealContentForToday() {
    var service = service();
    assertEquals(Map.of("available", false), service.getPublicDailyBriefing());
    service.upsertDailyBriefing(Map.of("date", "2000-01-01", "summaryZh", "历史"));
    assertEquals(Map.of("available", false), service.getPublicDailyBriefing());
    service.upsertDailyBriefing(Map.of("headlineZh", "无正文"));
    assertEquals(Map.of("available", false), service.getPublicDailyBriefing());
    service.upsertDailyBriefing(Map.of("summaryZh", "今日摘要"));
    assertEquals("今日摘要", service.getPublicDailyBriefing().get("summaryZh"));
  }

  @Test
  void cacheAndAudioAreIsolatedByPublishedRecommendation() {
    var service = service();
    assertEquals("", TianwenAiAnalysisService.buildEntryKey("nami", "123", ""));
    assertEquals("", TianwenAiAnalysisService.buildEntryKey("nami", "123", "pm_nami_123"));
    Map<String, Object> input = new LinkedHashMap<>(Map.of(
        "model", "nami", "matchId", "123", "recommendationId", "7",
        "entryKey", "nami_m_123", "summaryZh", "原始解读"));
    service.upsertAnalyses(List.of(input), false);
    var audio = new MockMultipartFile("audio", "a.mp3", "audio/mpeg", new byte[]{1, 2});
    assertThrows(ServiceException.class, () -> service.saveAudio("match", "nami_m_123", "", audio, null));
    service.saveAudio("match", "nami_r_7", "", audio, null);
    var view = service.buildDetailView(row(7), true);
    assertEquals("原始解读", view.get("summaryZh"));
    assertEquals(true, view.get("hasAudio"));
    assertFalse(service.buildDetailView(row(8), true).toString().contains("原始解读"));
    input.put("summaryZh", "更新解读");
    service.upsertAnalyses(List.of(input), false);
    assertEquals(false, service.buildDetailView(row(7), true).get("hasAudio"));
    input.put("recommendationId", "8");
    input.put("summaryZh", "不同版本");
    service.upsertAnalyses(List.of(input), false);
    assertEquals("更新解读", service.buildDetailView(row(7), true).get("summaryZh"));
    assertEquals("不同版本", service.buildDetailView(row(8), true).get("summaryZh"));
  }

  @Test
  void legacyMatchCacheRequiresAnExplicitMatchingRecommendation() throws Exception {
    var meta = Map.of("entryKey", "nami_m_123", "fileName", "old.json",
        "model", "nami", "matchId", "123", "recommendationId", "7", "summaryZh", "历史解读");
    Files.createDirectories(directory.resolve("items"));
    mapper.writeValue(directory.resolve("items/old.json").toFile(), meta);
    mapper.writeValue(directory.resolve("manifest.json").toFile(),
        Map.of("entries", Map.of("nami_m_123", meta)));
    var service = service();
    assertEquals("历史解读", service.buildDetailView(row(7), true).get("summaryZh"));
    assertFalse(service.buildDetailView(row(8), true).toString().contains("历史解读"));
    var old = row(7);
    old.remove("id");
    assertNull(service.buildDetailView(old, true));
  }
}
