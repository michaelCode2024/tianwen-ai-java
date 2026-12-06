package com.ruoyi.tianwen.util;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 把 football_prediction 的一行收成前端可展示的三份结果。未解锁时只保留玩法名称。 */
public final class TianwenPredictionView {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
  private static final Set<String> SETTLED = Set.of("1", "2", "3", "4", "5");

  private TianwenPredictionView() {}

  public static String platformOf(String model) {
    String value = model == null ? "" : model.trim().toLowerCase(Locale.ROOT);
    if ("nami".equals(value) || "antscore".equals(value) || "ant_score".equals(value)) {
      return "antscore";
    }
    return "nowscore";
  }

  public static boolean settled(Map<String, Object> row) {
    if (row == null) {
      return false;
    }
    for (String key : List.of("result_status", "euro_status", "ou_status", "asia_status")) {
      if (SETTLED.contains(text(row.get(key)))) {
        return true;
      }
    }
    return false;
  }

  public static Map<String, Object> fromRow(Map<String, Object> row, boolean allowed) {
    Map<String, Object> view = new LinkedHashMap<>();
    view.put("prediction_id", row.get("prediction_id"));
    view.put("model_version", row.get("model_version"));
    view.put("model_platform", row.get("model_platform"));
    view.put("match_id", text(row.get("match_id")));
    view.put("recommendation_id", row.get("recommendation_id"));
    view.put("league_name", row.get("league_name"));
    view.put("match_time", row.get("match_time"));
    view.put("home_team", row.get("home_team"));
    view.put("guest_team", row.get("away_team"));
    view.put("stage", row.get("snapshot_stage"));
    view.put("sport", "football");
    view.put("rate", resolveDisplayRate(row));
    view.put("locked", !allowed);
    view.put(
        "markets",
        List.of(
            market(
                "欧赔",
                row.get("euro_direction"),
                null,
                row.get("euro_odds"),
                row.get("euro_prob"),
                row.get("euro_kelly"),
                row.get("euro_status"),
                row.get("final_home_score"),
                row.get("final_away_score"),
                allowed),
            market(
                "大小球",
                row.get("ou_direction"),
                row.get("ou_line"),
                row.get("ou_odds"),
                row.get("ou_prob"),
                row.get("ou_kelly"),
                row.get("ou_status"),
                row.get("final_home_score"),
                row.get("final_away_score"),
                allowed),
            market(
                "让分",
                row.get("asia_direction"),
                row.get("asia_line"),
                row.get("asia_odds"),
                row.get("asia_prob"),
                row.get("asia_kelly"),
                row.get("asia_status"),
                row.get("final_home_score"),
                row.get("final_away_score"),
                allowed)));
    if (!allowed) {
      return view;
    }
    view.put("p_home", row.get("p_home"));
    view.put("p_draw", row.get("p_draw"));
    view.put("p_away", row.get("p_away"));
    view.put("score_home", row.get("score_home"));
    view.put("score_away", row.get("score_away"));
    view.put("lambda_home", row.get("lambda_home"));
    view.put("lambda_away", row.get("lambda_away"));
    view.put("elo_weight", row.get("elo_weight"));
    view.put("pick_market", row.get("pick_market"));
    view.put("pick_direction", row.get("pick_direction"));
    view.put("pick_handicap", row.get("pick_handicap"));
    view.put("pick_odds", row.get("pick_odds"));
    view.put("pick_kelly", row.get("pick_kelly"));
    view.put("final_home_score", row.get("final_home_score"));
    view.put("final_away_score", row.get("final_away_score"));
    view.put("has_ranking", !text(row.get("recommendation_id")).isBlank());
    view.put("ranking_status", row.get("ranking_status"));
    view.put("rankingStatusText", statusText(row.get("ranking_status")));
    view.put("rankingKind", resultKind(row.get("ranking_status")));
    view.put("ranking_market", row.get("ranking_market"));
    view.put("ranking_direction", row.get("ranking_direction"));
    view.put("ranking_handicap", row.get("ranking_handicap"));
    view.put("analysis", analysis(row.get("analysis_json")));
    return view;
  }

  private static Map<String, Object> market(
      String label,
      Object direction,
      Object handicap,
      Object odds,
      Object prob,
      Object kelly,
      Object status,
      Object homeScore,
      Object awayScore,
      boolean allowed) {
    Map<String, Object> item = new LinkedHashMap<>();
    item.put("label", label);
    item.put("locked", !allowed);
    if (!allowed) {
      return item;
    }
    item.put("direction", direction);
    item.put("available", direction != null && !text(direction).isBlank());
    item.put("handicap", handicap);
    item.put("odds", odds);
    item.put("prob", prob);
    item.put("kelly", kelly);
    int settledStatus = settleIfNeeded(label, direction, handicap, status, homeScore, awayScore);
    item.put("status", settledStatus);
    item.put("statusText", statusText(settledStatus));
    item.put("resultKind", resultKind(settledStatus));
    return item;
  }

  private static Map<String, Object> analysis(Object raw) {
    Map<String, Object> parsed = parseMap(raw);
    Object steps = parsed.get("steps");
    Map<String, Object> analysis = new LinkedHashMap<>();
    analysis.put("steps", steps instanceof List ? steps : new ArrayList<>());
    return analysis;
  }

  private static Map<String, Object> parseMap(Object raw) {
    if (raw instanceof Map<?, ?> map) {
      Map<String, Object> copy = new LinkedHashMap<>();
      map.forEach((key, value) -> copy.put(String.valueOf(key), value));
      return copy;
    }
    String text = null;
    if (raw instanceof byte[] bytes) {
      text = new String(bytes, StandardCharsets.UTF_8);
    } else if (raw != null) {
      text = String.valueOf(raw);
    }
    if (text == null || text.isBlank() || "null".equals(text)) {
      return Map.of();
    }
    try {
      return JSON.readValue(text, MAP_TYPE);
    } catch (Exception ignored) {
      return Map.of();
    }
  }

  public static String statusText(Object status) {
    return switch (text(status)) {
      case "1" -> "命中";
      case "2" -> "未中";
      case "3" -> "走水";
      case "4" -> "半中";
      case "5" -> "半输";
      default -> "待结算";
    };
  }

  public static String resultKind(Object status) {
    return switch (text(status)) {
      case "1", "4" -> "hit";
      case "2", "5" -> "miss";
      case "3" -> "push";
      default -> "pending";
    };
  }

  private static int settleIfNeeded(
      String label, Object direction, Object handicap, Object status, Object homeScore, Object awayScore) {
    int current = parseInt(status);
    if (SETTLED.contains(text(status))) {
      return current;
    }
    Integer home = parseScore(homeScore);
    Integer away = parseScore(awayScore);
    if (home == null || away == null || direction == null || text(direction).isBlank()) {
      return current;
    }
    return settlePick(label, text(direction), handicap, home, away);
  }

  private static int settlePick(String market, String direction, Object handicap, int home, int away) {
    if ("欧赔".equals(market)) {
      String actual = home > away ? "主胜" : home == away ? "平局" : "客胜";
      return direction.equals(actual) ? 1 : 2;
    }
    Double line = parseLine(handicap);
    if (line == null) {
      return 0;
    }
    if ("让分".equals(market) || "亚盘".equals(market)) {
      double margin = (home - away) + line;
      if ("主负盘".equals(direction) || "客胜盘".equals(direction)) {
        margin = -margin;
      }
      return quarterStatus(margin);
    }
    if ("大小球".equals(market)) {
      double margin = (home + away) - line;
      if ("小球".equals(direction)) {
        margin = -margin;
      }
      return quarterStatus(margin);
    }
    return 0;
  }

  private static int quarterStatus(double value) {
    double number = Math.round(value * 1_000_000d) / 1_000_000d;
    if (Math.abs(number) < 1e-9) {
      return 3;
    }
    double frac = Math.abs(number) % 1;
    if (frac == 0.0 || frac == 0.5) {
      return number > 0 ? 1 : 2;
    }
    if (number > 0) {
      return Math.abs(number) < 0.5 ? 4 : 1;
    }
    return Math.abs(number) < 0.5 ? 5 : 2;
  }

  private static int parseInt(Object value) {
    if (value instanceof Number number) {
      return number.intValue();
    }
    try {
      return Integer.parseInt(text(value));
    } catch (Exception e) {
      return 0;
    }
  }

  private static Integer parseScore(Object value) {
    if (value == null || text(value).isBlank() || "null".equals(text(value))) {
      return null;
    }
    if (value instanceof Number number) {
      return number.intValue();
    }
    try {
      return (int) Math.round(Double.parseDouble(text(value)));
    } catch (Exception e) {
      return null;
    }
  }

  private static Double parseLine(Object value) {
    if (value == null || text(value).isBlank() || "null".equals(text(value))) {
      return null;
    }
    if (value instanceof Number number) {
      return number.doubleValue();
    }
    try {
      return Double.parseDouble(text(value));
    } catch (Exception e) {
      return null;
    }
  }

  private static String text(Object value) {
    return value == null ? "" : String.valueOf(value).trim();
  }

  /**
   * 为赛前预测条目计算展示与排序用 AI 指数。
   * 优先采用关联主推记录的真实分值；无关联时依据三套赛前概率估算并约束低级别赛事上限。
   *
   * @param row 数据库赛前预测行
   * @return 规范化后的 AI 指数分值
   */
  private static double resolveDisplayRate(Map<String, Object> row) {
    Double rankingRate = parseLine(row.get("ranking_rate"));
    if (rankingRate != null && rankingRate > 0) {
      return Math.round(rankingRate * 100.0) / 100.0;
    }
    double maxProb = 0.50;
    for (String key : List.of("asia_prob", "ou_prob", "euro_prob", "p_home", "p_away")) {
      Double p = parseLine(row.get(key));
      if (p != null && p > maxProb && p <= 0.95) {
        maxProb = p;
      }
    }
    double score = 80.0 + Math.min(1.0, Math.max(0.0, maxProb - 0.50) / 0.18) * 13.5;
    String lg = text(row.get("league_name")).toUpperCase(Locale.ROOT);
    if (lg.contains("U17") || lg.contains("U19") || lg.contains("U20") || lg.contains("U21")
        || lg.contains("U23") || lg.contains("女") || lg.contains("青") || lg.contains("预备")) {
      score = Math.min(score, 84.0);
    }
    return Math.round(Math.max(80.0, Math.min(93.5, score)) * 100.0) / 100.0;
  }
}
