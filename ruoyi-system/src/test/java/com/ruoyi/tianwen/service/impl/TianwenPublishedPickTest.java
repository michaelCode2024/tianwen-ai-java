package com.ruoyi.tianwen.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.config.TianwenAiProperties;
import com.ruoyi.tianwen.domain.TianwenAccessResult;
import com.ruoyi.tianwen.mapper.TianwenRecommendOverrideMapper;
import com.ruoyi.tianwen.mapper.TianwenRecommendationMapper;
import com.ruoyi.tianwen.mapper.TianwenUnlockMapper;
import com.ruoyi.tianwen.service.ITianwenAnalyticsService;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

class TianwenPublishedPickTest {
  private final TianwenRecommendationMapper mapper = mock(TianwenRecommendationMapper.class);
  private final TianwenRecommendOverrideMapper overrides = mock(TianwenRecommendOverrideMapper.class);
  private final TianwenRecommendationServiceImpl service = new TianwenRecommendationServiceImpl(
      new TianwenAiProperties(), mapper, mock(TianwenUnlockMapper.class), overrides,
      (user, rec, manual) -> new TianwenAccessResult(true, "settled", "", null, false, null, null, null),
      mock(TianwenAiAnalysisService.class), mock(ITianwenAnalyticsService.class), new ObjectMapper());

  private Map<String, Object> row(int status) {
    return new LinkedHashMap<>(Map.of("id", 42L, "sport", "basketball", "model", "jiebao",
        "match_id", "123", "market", "大小分", "direction", "小分", "handicap", 155.5,
        "rate", 91.4, "result_status", status));
  }

  @Test
  void detailKeepsIdDoesNotFabricateScoreOrBindOtherSnapshot() {
    assertThrows(ServiceException.class, () -> service.detail("pm_jiebao_123", Map.of(), null));
    verifyNoInteractions(mapper);
    when(mapper.selectPublishedById(42L)).thenReturn(row(3));
    for (int pass = 0; pass < 2; pass++) {
      var detail = service.detail("42", Map.of(), null);
      Map<?, ?> item = (Map<?, ?>) detail.get("item");
      assertEquals("42", String.valueOf(item.get("id")));
      assertEquals(false, item.get("hit"));
      assertEquals(true, item.get("settled"));
      assertNull(item.get("script"));
      assertNull(detail.get("prediction"));
    }
    verify(mapper).selectPublishedById(42L);
    verify(mapper, never()).selectReplayPrediction(any(), any());
    verifyNoInteractions(overrides);
  }

  private Map<String, Object> publishedFootball() {
    Map<String, Object> r = row(3);
    r.putAll(Map.of("snapshot_id", 8L, "model_platform", "nowscore", "model_version", "v2",
        "sport", "football", "market", "大小球", "direction", "小球", "handicap", 2.5,
        "odds", 0.98, "published_at", "2026-12-01 14:00:00"));
    return r;
  }

  @Test
  void frozenSnapshotIncludesOnlyThePublishedMarketAndUsesThePickSettlement() {
    when(mapper.selectPublishedById(42L)).thenReturn(publishedFootball());
    Map<String, Object> p = new LinkedHashMap<>(Map.of(
        "snapshot_id", 8L, "match_id", "123", "model_platform", "nowscore", "model_version", "v2",
        "pick_market", "大小球", "pick_direction", "小球", "pick_odds", 0.98, "pick_handicap", 2.5,
        "score_home", 1, "score_away", 0));
    p.put("result_status", 1);
    when(mapper.selectPublishedPrediction(42L, 8L)).thenReturn(List.of(p));
    var result = (Map<?, ?>) service.detail("42", Map.of(), null).get("prediction");
    assertEquals(1, result.get("score_home"));
    var markets = (List<?>) result.get("markets");
    assertEquals(1, markets.size());
    assertEquals("小球", ((Map<?, ?>) markets.get(0)).get("direction"));
    assertEquals(3, ((Map<?, ?>) markets.get(0)).get("status"));
    p.put("pick_odds", 0.87);
    assertNull(service.detail("42", Map.of(), null).get("prediction"));
    when(mapper.selectPublishedPrediction(42L, 8L)).thenReturn(List.of(p, p));
    assertNull(service.detail("42", Map.of(), null).get("prediction"));
  }

  @Test
  void lockedDetailCannotExposePredictionOrHistoricalDifferences() {
    var locked = new TianwenRecommendationServiceImpl(
        new TianwenAiProperties(), mapper, mock(TianwenUnlockMapper.class), overrides,
        (user, rec, manual) -> new TianwenAccessResult(false, "locked", "", null, false, null, null, null),
        mock(TianwenAiAnalysisService.class), mock(ITianwenAnalyticsService.class), new ObjectMapper());
    when(mapper.selectPublishedById(42L)).thenReturn(publishedFootball());
    when(mapper.selectMatchHistory("123", 42L, 20)).thenReturn(List.of(publishedFootball()));
    var result = locked.detail("42", Map.of(), null);
    assertNull(result.get("prediction"));
    assertNull(((Map<?, ?>) result.get("item")).get("snapshot_id"));
    assertNull(((Map<?, ?>) ((List<?>) result.get("history")).get(0)).get("change"));
    verify(mapper, never()).selectPublishedPrediction(any(), any());
  }

  @Test
  void publishedSnapshotJoinRejectsMismatchAndPostPublicationData() throws Exception {
    var config = TianwenPublishedAnalyticsTest.configuration();
    String sql = config.getMappedStatement(TianwenRecommendationMapper.class.getName() + ".selectPublishedPrediction")
        .getBoundSql(Map.of("id", 42L, "snapshotId", 8L)).getSql();
    try (var db = TianwenPublishedAnalyticsTest.database(); var st = db.createStatement()) {
      st.execute("""
          ALTER TABLE football_ai_recommend_record ADD (
             snapshot_id BIGINT, model_platform VARCHAR(30), model_version VARCHAR(32),
             direction VARCHAR(10), handicap DECIMAL(8,3), odds DECIMAL(10,4))
          """);
      st.execute("""
          INSERT INTO football_ai_recommend_record
            (id,match_id,result_status,snapshot_id,model_platform,model_version,direction,handicap,odds,published_at)
            VALUES(42,'123',3,8,'nowscore','v2','小球',2.5,0.98,'2026-12-01 14:00:00')
          """);
      st.execute("""
          CREATE TABLE football_feature_snapshot AS SELECT snapshot_id AS id, model_platform, model_version,
             match_id, match_time, stage, published_at AS captured_at FROM football_ai_recommend_record
          """);
      st.execute("""
          CREATE TABLE football_prediction AS SELECT id, snapshot_id, model_platform, model_version, match_id,
            1 score_home, 0 score_away, 0.4 p_home, 0.3 p_draw, 0.3 p_away, market pick_market,
            direction pick_direction, handicap pick_handicap, odds pick_odds, 0.1 pick_kelly, create_time,
            0.52 ou_prob, direction ou_direction, handicap ou_line, odds ou_odds,
            0.5 asia_prob, direction asia_direction, handicap asia_line, odds asia_odds,
            0.4 euro_prob, direction euro_direction, odds euro_odds FROM football_ai_recommend_record
          """);
      try (var stmt = db.prepareStatement(sql)) {
        stmt.setLong(1, 42);
        stmt.setLong(2, 8);
        try (var rs = stmt.executeQuery()) {
          assertTrue(rs.next());
          assertEquals(0.52, rs.getDouble("pick_prob"));
        }
        db.setAutoCommit(false);
        for (String edit : List.of("pick_odds=1.02", "pick_handicap=2.75", "pick_direction='大球'",
            "pick_market='亚盘'", "model_version='v1'", "model_platform='antscore'", "snapshot_id=9",
            "match_id='456'", "ou_line=3.5", "create_time='2026-12-01 14:00:01'")) {
          st.execute("UPDATE football_prediction SET " + edit);
          try (var rs = stmt.executeQuery()) {
            assertFalse(rs.next(), edit);
          }
          db.rollback();
        }
        st.execute("UPDATE football_feature_snapshot SET match_time='2026-12-01 16:00:10'");
        try (var rs = stmt.executeQuery()) {
          assertFalse(rs.next());
        }
      }
    }
  }

  @Test
  void h5CacheAndFiltersCannotReintroduceNonPublishedPicks() {
    when(mapper.selectFastList(any())).thenReturn(List.of(row(4)));
    for (int pass = 0; pass < 2; pass++) {
      var response = service.list(Map.of("min_rate", "0", "recommend_role", "all",
          "quick", "hit", "is_latest", "0"), null);
      var items = (List<?>) response.get("items");
      assertEquals(1, items.size());
      assertEquals(true, ((Map<?, ?>) items.get(0)).get("hit"));
    }
    verify(mapper).selectFastList(argThat(q -> Boolean.TRUE.equals(q.get("publicOnly"))
        && Double.valueOf(90).equals(q.get("minRate")) && "primary".equals(q.get("recommendRole"))
        && Integer.valueOf(1).equals(q.get("isLatest"))));
    verifyNoInteractions(overrides);
    verify(mapper, never()).selectPredictionsByDate(any(), any(), any());
  }

  @Test
  void expiredUpcomingCacheDoesNotShowStartedMatches() {
    Map<String, Object> started = row(0);
    started.put("match_time", "2000-01-01 15:00:00");
    when(mapper.selectFastList(any())).thenReturn(List.of(started));
    assertEquals(List.of(), service.list(Map.of("quick", "upcoming"), null).get("items"));
  }

  @Test
  void homepageUsesFirstPublicationBeforeScoreOrWinFiltering() {
    Map<String, Object> first = row(2);
    first.put("id", 10L);
    first.put("match_time", "2026-01-05 20:00:00");
    first.put("create_time", "2026-01-05 09:00:00");
    Map<String, Object> peer = new LinkedHashMap<>(first);
    peer.put("id", 11L);
    peer.put("published_at", "2026-01-05 10:00:00");
    peer.put("model", "nami");
    peer.put("rate", 99D);
    peer.put("result_status", 1);
    when(mapper.selectHomeLatest(any())).thenReturn(List.of(peer, first));
    var home = service.homeLatest(Map.of("min_rate", "80"), null);
    assertEquals(1, home.get("count"));
    assertEquals(0, home.get("hitCount"));
    assertEquals(0, service.homeLatest(Map.of("min_rate", "95"), null).get("count"));
    first.put("result_status", 0);
    assertEquals(0, service.homeLatest(Map.of("limit", "15"), null).get("count"));
    assertEquals("10", String.valueOf(((Map<?, ?>) ((List<?>) home.get("items")).get(0)).get("id")));
    verify(mapper).selectUpcomingBestRecommendations(argThat(q ->
        Double.valueOf(90).equals(q.get("minRate")) && Boolean.TRUE.equals(q.get("publicOnly"))));
  }

  @Test
  void publicQueriesUseTheSamePrematchAndDeduplicationRules() throws Exception {
    Configuration config = new Configuration();
    String resource = "mapper/tianwen/TianwenRecommendationMapper.xml";
    try (InputStream in = getClass().getClassLoader().getResourceAsStream(resource)) {
      new XMLMapperBuilder(in, config, resource, config.getSqlFragments()).parse();
    }
    String namespace = TianwenRecommendationMapper.class.getName() + ".";
    for (String method : List.of("selectFastList", "selectFastCounts", "selectHomeLatest",
        "selectPublishedById", "selectMatchHistory", "selectUpcomingBestRecommendations",
        "selectUpcomingRecommendationsByRange", "selectRecommendationDays")) {
      var params = Map.of("q", Map.of("publicOnly", true, "quick", "hit", "sport", "football"));
      String sql = config.getMappedStatement(namespace + method).getBoundSql(params)
          .getSql().replaceAll("\\s+", " ");
      assertFalse(sql.contains("${"), method);
      assertTrue(sql.contains("r.rate >= 90"), method);
      assertTrue(sql.contains("r.create_time < r.match_time"), method);
      assertTrue(sql.contains("COALESCE(r.published_at, r.create_time) < r.match_time"), method);
      assertTrue(sql.contains("COALESCE(r.recommend_role, 'primary') = 'primary'"), method);
      assertTrue(sql.contains("prior_pick.match_id = r.match_id"), method);
      assertFalse(sql.contains("football_prediction"), method);
      if (method.startsWith("selectFast")) {
        assertTrue(sql.contains("r.result_status IN (1,4)"));
        assertFalse(sql.contains("r.result_status IN (1,3,4)"));
      }
    }
  }
}
