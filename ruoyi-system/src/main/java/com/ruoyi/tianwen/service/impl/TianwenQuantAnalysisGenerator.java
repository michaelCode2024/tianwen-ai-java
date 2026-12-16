package com.ruoyi.tianwen.service.impl;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 没有外部解读时，只汇总当前推荐已提供的字段。 */
final class TianwenQuantAnalysisGenerator {
  private static final String MISSING = "—";

  private TianwenQuantAnalysisGenerator() {}

  private record Labels(
      String title, String rating, String odds, String implied, String unlock, String note,
      String finalScore, List<String> outcomes) {}

  // 索引 1 至 5 与 result_status 一致，0 无结算文案。
  private static final Map<String, Labels> LABELS = Map.of(
      "zh", new Labels("推荐数据", "评分", "十进制赔率", "隐含概率", "解锁查看方向与盘口。",
          "评分用于排序。隐含概率按单边赔率倒数计算，未去除机构利润。", "终场比分",
          List.of("", "全赢", "全输", "走水", "半赢", "半输")),
      "en", new Labels("Pick details", "Rating", "Decimal odds", "Implied probability",
          "Unlock to see the pick and line.",
          "The rating ranks picks. Implied probability is the reciprocal of the odds, including margin.",
          "Final score", List.of("", "Win", "Loss", "Push", "Half win", "Half loss")),
      "es", new Labels("Detalles del pronóstico", "Índice", "Cuota decimal", "Probabilidad implícita",
          "Desbloquea para ver el pronóstico y la línea.",
          "El índice ordena los pronósticos. La probabilidad implícita es el inverso de la cuota e incluye el margen.",
          "Marcador final", List.of("", "Ganada", "Perdida", "Reembolso", "Media ganancia", "Media pérdida")),
      "ja", new Labels("予測データ", "指数", "オッズ", "暗黙確率", "ロック解除で予測とラインを表示します。",
          "指数は順位付けに使用します。暗黙確率はオッズの逆数で、マージンを含みます。", "最終スコア",
          List.of("", "全勝", "全敗", "払い戻し", "半勝", "半敗")),
      "ko", new Labels("추천 정보", "지수", "소수 배당률", "내재 확률", "잠금을 해제하면 추천과 기준점을 볼 수 있습니다.",
          "지수는 순위에 사용됩니다. 내재 확률은 배당률의 역수이며 마진을 포함합니다.", "최종 점수",
          List.of("", "승", "패", "환불", "절반 승", "절반 패")),
      "pt", new Labels("Dados do prognóstico", "Índice", "Odd decimal", "Probabilidade implícita",
          "Desbloqueie para ver o prognóstico e a linha.",
          "O índice ordena os prognósticos. A probabilidade implícita é o inverso da odd e inclui a margem.",
          "Placar final", List.of("", "Vitória", "Derrota", "Reembolso", "Meia vitória", "Meia derrota")));

  static Map<String, Object> buildDetailView(
      Map<String, Object> row, String entryKey, boolean canView) {
    if (row == null || row.isEmpty()) return null;
    Double price = decimalOdds(row);
    String odds = price == null ? MISSING : String.format(Locale.US, "%.2f", price);
    String implied = price == null ? MISSING : String.format(Locale.US, "%.1f%%", 100 / price);
    double rating = number(row.get("rate"));
    String score = rating >= 0 && rating <= 100 ? String.format(Locale.US, "%.1f", rating) : MISSING;
    double status = number(row.get("result_status"));
    int result = status >= 1 && status <= 5 && status == Math.rint(status) ? (int) status : 0;
    String home = str(row.get("home_team"));
    String guest = str(row.get("guest_team"));
    String fixture = home.isEmpty() || guest.isEmpty()
        ? str(row.get("league_name")) : home + " vs " + guest;
    String line = (str(row.get("market")) + " " + selectedLine(row)).trim();
    String direction = display(row.get("direction"));
    if (List.of("亚盘", "让分").contains(str(row.get("market")))) {
      direction = switch (direction) {
        case "客胜", "客胜盘", "主负", "主负盘" -> "客队";
        case "主胜", "主胜盘" -> "主队";
        default -> direction;
      };
    }
    String selection = line + " · " + direction;
    String actual = display(row.get("actualScore"));

    Map<String, Object> view = new LinkedHashMap<>();
    view.put("available", true);
    view.put("locked", !canView);
    view.put("stageTag", result > 0 ? "复盘" : number(row.get("recommend_minute")) > 0 ? "滚球" : "赛前");
    Map<String, Map<String, Object>> i18n = new LinkedHashMap<>();
    LABELS.forEach((lang, label) -> {
      Map<String, Object> block = new LinkedHashMap<>();
      String rank = label.rating() + " " + score;
      block.put("teaser", rank + " · " + label.unlock());
      if (canView) {
        String priceText = label.odds() + " " + odds;
        String impliedText = label.implied() + " " + implied;
        block.put("headline", fixture + " · " + label.title());
        block.put("summary", String.join(" · ", selection, rank, priceText, impliedText));
        block.put("dualModel", "");
        block.put("lineFlow", "");
        block.put("riskNote", label.note());
        block.put("postMatchReview", result == 0 ? ""
            : label.finalScore() + " " + actual + " · " + label.outcomes().get(result));
        block.put("tags", List.of(rank, priceText, impliedText));
      }
      if ("zh".equals(lang) || "en".equals(lang)) {
        String suffix = "zh".equals(lang) ? "Zh" : "En";
        block.forEach((key, value) -> view.put(key + suffix, value));
      } else {
        i18n.put(lang, block);
      }
    });
    view.put("i18n", i18n);
    view.put("hasAudio", false);
    if (canView) {
      view.put("entryKey", entryKey);
      view.put("updatedAt", str(row.get("update_time")));
      view.put("manualLocked", false);
      String id = str(row.get("id"));
      if (!str(entryKey).isEmpty() && id.matches("[1-9][0-9]*")) {
        String base = "/api/h5/ai-tts?type=match&id=" + id
            + "&rev=" + TianwenAiAnalysisService.computeRevisionKey(row);
        view.put("audioUrlZh", base + "&lang=zh");
        view.put("audioUrlEn", base + "&lang=en");
        view.put("hasAudio", true);
      }
    }
    return view;
  }

  /** 数据库的让分和让球均为主队视角，展示时换算到所选队。 */
  private static String selectedLine(Map<String, Object> row) {
    String market = str(row.get("market"));
    if (!"让分".equals(market) && !"亚盘".equals(market)) return str(row.get("handicap"));
    double line = number(row.get("handicap"));
    if (!Double.isFinite(line)) return MISSING;
    String direction = str(row.get("direction"));
    if (direction.contains("客胜") || direction.contains("主负")) line = -line;
    return (line > 0 ? "+" : "") + BigDecimal.valueOf(line).stripTrailingZeros().toPlainString();
  }

  /** 赔率类型仅按明确的单位或旧版球种玩法约定解析。 */
  static Double decimalOdds(Map<String, Object> row) {
    double raw = number(row.get("odds"));
    if (!(raw > 0)) return null;
    String format = str(row.get("odds_format")).toLowerCase(Locale.ROOT);
    if (format.isEmpty()) {
      String market = str(row.get("market"));
      if ("basketball".equalsIgnoreCase(str(row.get("sport")))
          || List.of("胜负", "让分", "大小分", "欧赔").contains(market)) {
        format = "decimal";
      } else if (List.of("亚盘", "大小球", "角球大小", "角球大小球").contains(market)) {
        format = "hong_kong";
      }
    }
    double price = switch (format) {
      case "decimal" -> raw;
      case "hong_kong", "hk" -> 1.0 + raw;
      default -> Double.NaN;
    };
    return Double.isFinite(price) && price > 1 ? price : null;
  }

  static Map<String, Object> buildDailyBriefing() {
    return Map.of("available", false);
  }

  private static double number(Object raw) {
    try {
      double value = Double.parseDouble(str(raw));
      return Double.isFinite(value) ? value : Double.NaN;
    } catch (NumberFormatException e) {
      return Double.NaN;
    }
  }

  private static String display(Object value) {
    String text = str(value);
    return text.isEmpty() ? MISSING : text;
  }

  private static String str(Object value) {
    return value == null ? "" : String.valueOf(value).trim();
  }
}
