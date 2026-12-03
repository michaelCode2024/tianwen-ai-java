package com.ruoyi.tianwen.util;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 天问体育双语标准化词典与长尾 SEO 辅助工具类。
 *
 * <p>负责联赛名与球队名英文化（含 NBA 同名队名消歧与零中文兜底）、玩法与方向翻译、
 * 主流可收录赛事分级判定、6 大常青联赛专页元数据定义，以及语义化对阵 URL Slug 编解码。
 */
public final class TianwenSportsDict {

  private static final Pattern CJK_PATTERN = Pattern.compile("[\\u4e00-\\u9fff]");
  private static final Pattern SYNTHETIC_ID_IN_SLUG =
      Pattern.compile("^(?:.*-)?(pm_(?:jiebao|nami)_[A-Za-z0-9_-]{1,48})$");
  private static final Pattern NUMERIC_ID_IN_SLUG =
      Pattern.compile("^(?:[a-z0-9-]+-)?(\\d+)$");

  private static final Map<String, String> LEAGUE_DICT = new HashMap<>();
  private static final Map<String, String> TEAM_DICT = new HashMap<>();
  private static final Map<String, String> NBA_TEAM_DICT = new HashMap<>();
  private static final Map<String, String> HANZI_SYLLABLE = new HashMap<>();
  private static final List<LeagueHubSpec> LEAGUE_HUBS = new ArrayList<>();
  private static final Map<String, LeagueHubSpec> LEAGUE_HUB_BY_SLUG = new LinkedHashMap<>();

  private static final Set<String> INDEXABLE_LEAGUE_KEYWORDS =
      Set.of(
          "英超", "英格兰超级联赛", "PREMIER LEAGUE",
          "欧冠", "欧冠杯", "欧洲冠军联赛", "欧冠联", "CHAMPIONS LEAGUE",
          "欧联", "欧联杯", "EUROPA LEAGUE",
          "欧协联", "CONFERENCE LEAGUE",
          "西甲", "西班牙甲级联赛", "LA LIGA",
          "意甲", "意大利甲级联赛", "SERIE A",
          "德甲", "德国甲级联赛", "BUNDESLIGA",
          "法甲", "法国甲级联赛", "LIGUE 1",
          "荷甲", "EREDIVISIE",
          "葡超", "PRIMEIRA LIGA",
          "英冠", "CHAMPIONSHIP",
          "英甲", "LEAGUE ONE",
          "苏超", "SCOTTISH PREMIERSHIP",
          "土超", "SUPER LIG",
          "比甲", "奥甲", "瑞士超", "丹超", "挪超", "瑞典超", "捷甲",
          "沙特联", "SAUDI PRO LEAGUE",
          "美职联", "MLS",
          "巴甲", "巴西甲", "BRASILEIRAO",
          "阿甲", "墨超", "LIGA MX",
          "日职", "日职联", "日职乙", "韩K联", "澳超", "中超",
          "亚冠", "亚冠精英",
          "欧国联", "世预赛", "世界杯", "欧洲杯", "美洲杯", "非洲杯",
          "足总杯", "英足总杯", "英联杯", "国王杯", "西杯", "德国杯", "意杯", "意大利杯", "法杯", "法国杯", "荷兰杯",
          "NBA", "美职篮", "WNBA", "CBA", "欧篮联", "EUROLEAGUE");

  private static final List<String> NON_INDEXABLE_TOKENS =
      List.of(
          "U17", "U18", "U19", "U20", "U21", "U23",
          "大学", "学锦", "预备", "友谊", "业余", "地区",
          "印班超", "印德联", "印展联", "西协丙", "以乙", "意青",
          "港甲", "台甲", "中冠", "青年队", "女足U", "世女");

  static {
    loadJsonDict();
    initNbaDict();
    initHanziSyllables();
    initLeagueHubs();
  }

  private TianwenSportsDict() {}

  private static void loadJsonDict() {
    try (InputStream is =
        TianwenSportsDict.class.getResourceAsStream("/tianwen/sports_en_dict.json")) {
      if (is == null) return;
      ObjectMapper mapper = new ObjectMapper();
      Map<String, Map<String, String>> root =
          mapper.readValue(is, new TypeReference<Map<String, Map<String, String>>>() {});
      if (root.get("leagues") != null) {
        LEAGUE_DICT.putAll(root.get("leagues"));
      }
      if (root.get("teams") != null) {
        TEAM_DICT.putAll(root.get("teams"));
      }
    } catch (Exception ignored) {
    }
  }

  private static void initNbaDict() {
    String[][] pairs = {
      {"亚特兰大老鹰", "Atlanta Hawks"}, {"老鹰", "Atlanta Hawks"},
      {"波士顿凯尔特人", "Boston Celtics"}, {"凯尔特人", "Boston Celtics"}, {"绿军", "Boston Celtics"},
      {"布鲁克林篮网", "Brooklyn Nets"}, {"篮网", "Brooklyn Nets"},
      {"夏洛特黄蜂", "Charlotte Hornets"}, {"黄蜂", "Charlotte Hornets"},
      {"芝加哥公牛", "Chicago Bulls"}, {"公牛", "Chicago Bulls"},
      {"克利夫兰骑士", "Cleveland Cavaliers"}, {"骑士", "Cleveland Cavaliers"},
      {"达拉斯独行侠", "Dallas Mavericks"}, {"独行侠", "Dallas Mavericks"}, {"小牛", "Dallas Mavericks"},
      {"丹佛掘金", "Denver Nuggets"}, {"掘金", "Denver Nuggets"},
      {"底特律活塞", "Detroit Pistons"}, {"活塞", "Detroit Pistons"},
      {"金州勇士", "Golden State Warriors"}, {"勇士", "Golden State Warriors"},
      {"休斯顿火箭", "Houston Rockets"}, {"火箭", "Houston Rockets"},
      {"印第安纳步行者", "Indiana Pacers"}, {"步行者", "Indiana Pacers"},
      {"洛杉矶快船", "LA Clippers"}, {"快船", "LA Clippers"},
      {"洛杉矶湖人", "Los Angeles Lakers"}, {"湖人", "Los Angeles Lakers"},
      {"孟菲斯灰熊", "Memphis Grizzlies"}, {"灰熊", "Memphis Grizzlies"},
      {"迈阿密热火", "Miami Heat"}, {"热火", "Miami Heat"},
      {"密尔沃基雄鹿", "Milwaukee Bucks"}, {"雄鹿", "Milwaukee Bucks"},
      {"明尼苏达森林狼", "Minnesota Timberwolves"}, {"森林狼", "Minnesota Timberwolves"},
      {"新奥尔良鹈鹕", "New Orleans Pelicans"}, {"鹈鹕", "New Orleans Pelicans"},
      {"纽约尼克斯", "New York Knicks"}, {"尼克斯", "New York Knicks"},
      {"俄克拉荷马城雷霆", "Oklahoma City Thunder"}, {"雷霆", "Oklahoma City Thunder"},
      {"奥兰多魔术", "Orlando Magic"}, {"魔术", "Orlando Magic"},
      {"费城76人", "Philadelphia 76ers"}, {"76人", "Philadelphia 76ers"},
      {"菲尼克斯太阳", "Phoenix Suns"}, {"太阳", "Phoenix Suns"},
      {"波特兰开拓者", "Portland Trail Blazers"}, {"开拓者", "Portland Trail Blazers"},
      {"萨克拉门托国王", "Sacramento Kings"}, {"国王", "Sacramento Kings"},
      {"圣安东尼奥马刺", "San Antonio Spurs"}, {"马刺", "San Antonio Spurs"},
      {"多伦多猛龙", "Toronto Raptors"}, {"猛龙", "Toronto Raptors"},
      {"犹他爵士", "Utah Jazz"}, {"爵士", "Utah Jazz"},
      {"华盛顿奇才", "Washington Wizards"}, {"奇才", "Washington Wizards"}
    };
    for (String[] p : pairs) {
      NBA_TEAM_DICT.put(p[0], p[1]);
    }
  }

  private static void initHanziSyllables() {
    String raw =
        "阿:a,亚:ya,埃:ai,奥:ao,安:an,巴:ba,伯:bo,贝:bei,比:bi,波:bo,布:bu,博:bo,白:bai,班:ban,邦:bang,北:bei,"
            + "查:cha,切:qie,城:city,川:chuan,达:da,大:da,丹:dan,德:de,迪:di,蒂:di,东:dong,多:duo,都:du,顿:dun,杜:du,尔:er,"
            + "法:fa,菲:fei,芬:fen,佛:fo,福:fu,弗:fu,夫:fu,富:fu,加:jia,格:ge,哥:ge,根:gen,工:gong,古:gu,关:guan,广:guang,"
            + "国:guo,哈:ha,海:hai,汉:han,豪:hao,赫:he,荷:he,黑:hei,亨:heng,红:red,洪:hong,华:hua,皇:royal,霍:huo,吉:ji,"
            + "基:ji,济:ji,加:jia,简:jian,建:jian,江:jiang,杰:jie,金:jin,京:jing,经:jing,九:jiu,居:ju,卡:ka,开:kai,凯:kai,"
            + "康:kang,科:ke,克:ke,肯:ken,库:ku,昆:kun,拉:la,莱:lai,兰:lan,朗:lang,劳:lao,勒:le,雷:lei,里:li,利:li,"
            + "立:li,联:united,列:lie,林:lin,灵:ling,刘:liu,龙:long,卢:lu,鲁:lu,路:lu,罗:luo,洛:luo,马:ma,玛:ma,麦:mai,"
            + "曼:man,梅:mei,美:mei,蒙:meng,米:mi,明:ming,摩:mo,莫:mo,墨:mo,木:mu,穆:mu,纳:na,南:south,尼:ni,宁:ning,"
            + "牛:niu,纽:new,诺:nuo,欧:ou,帕:pa,佩:pei,皮:pi,平:ping,浦:pu,普:pu,奇:qi,齐:qi,乔:qiao,切:qie,青:qing,"
            + "热:re,日:ri,荣:rong,瑞:rui,萨:sa,塞:sai,桑:sang,森:sen,沙:sha,山:shan,上:shang,申:shen,圣:saint,胜:sheng,"
            + "狮:lion,十:shi,石:shi,史:shi,世:world,士:shi,水:shui,斯:si,苏:su,索:suo,塔:ta,台:tai,太:tai,泰:tai,坦:tan,"
            + "汤:tang,唐:tang,特:te,提:ti,天:tian,田:tian,铁:tie,通:tong,图:tu,土:tu,托:tuo,瓦:wa,万:wan,威:wei,维:wei,"
            + "伟:wei,文:wen,沃:wo,乌:wu,武:wu,西:west,希:xi,锡:xi,夏:xia,仙:xian,香:xiang,小:xiao,新:new,星:star,雄:xiong,"
            + "修:xiu,雅:ya,亚:ya,岩:yan,扬:yang,伊:yi,依:yi,意:yi,英:eng,永:yong,尤:you,游:you,友:you,于:yu,鱼:yu,"
            + "宇:yu,玉:yu,元:yuan,约:yue,越:yue,云:yun,泽:ze,扎:zha,展:zhan,张:zhang,长:chang,镇:zhen,正:zheng,之:zhi,"
            + "中:zhong,忠:zhong,洲:zhou,朱:zhu,庄:zhuang,兹:zi,宗:zong,祖:zu,左:zuo,奥:ao,恩:en,昂:ang,佩:pei,伦:lun,"
            + "堡:burg,村:mura,町:machi,崎:saki,岛:shima,川:kawa,桥:hashi,山:yama,本:moto,井:i,野:no,田:da,冈:oka";
    for (String entry : raw.split(",")) {
      String[] kv = entry.split(":");
      if (kv.length == 2) {
        HANZI_SYLLABLE.put(kv[0], kv[1]);
      }
    }
  }

  private static void initLeagueHubs() {
    addHub(
        new LeagueHubSpec(
            "premier-league",
            "football",
            "Premier League",
            "英超",
            "Premier League AI Predictions & Probabilities | Tianwen",
            "今日英超 AI 预测与双模型赛前分析 · 泊松比分推演 | 天问体育",
            "Daily English Premier League AI match predictions, Poisson expected-goal probabilities, and verified 30-day settled records.",
            "覆盖英超全部焦点赛事的捷报基本面与纳米盘赔双引擎量化预测、泊松比分推演与透明复盘账本。",
            List.of("英超", "英格兰超级联赛", "PREMIER LEAGUE")));
    addHub(
        new LeagueHubSpec(
            "champions-league",
            "football",
            "UEFA Champions League",
            "欧冠",
            "Champions League AI Predictions & Match Probabilities | Tianwen",
            "今日欧冠杯 AI 预测与赛前量化分析 · 实盘复盘 | 天问体育",
            "UEFA Champions League quantitative match projections, Poisson score probabilities, and transparent post-match verification.",
            "欧冠联赛阶段与淘汰赛全覆盖，融合捷报基本面与纳米高频盘赔信号，历史战绩公开可查。",
            List.of("欧冠", "欧冠杯", "欧洲冠军联赛", "欧冠联", "CHAMPIONS LEAGUE")));
    addHub(
        new LeagueHubSpec(
            "la-liga",
            "football",
            "La Liga",
            "西甲",
            "La Liga AI Predictions & Quantitative Picks | Tianwen Sports",
            "今日西甲 AI 预测与赛前泊松模型分析 | 天问体育",
            "Spanish La Liga quantitative match analysis, Asian handicap & totals confidence ratings, and verified historical results.",
            "西甲联赛双模型赛前评分、亚盘与大小球量化方向及已完场公开复盘记录。",
            List.of("西甲", "西班牙甲级联赛", "LA LIGA")));
    addHub(
        new LeagueHubSpec(
            "serie-a",
            "football",
            "Serie A",
            "意甲",
            "Serie A AI Predictions & Football Quant Analytics | Tianwen",
            "今日意甲 AI 预测与双引擎赛事量化分析 | 天问体育",
            "Italian Serie A AI match projections, Poisson goal modeling, and auditable post-match track records.",
            "意甲焦点赛事双模型赛前研判、泊松胜平负概率与近 30 日实盘核验结果。",
            List.of("意甲", "意大利甲级联赛", "SERIE A")));
    addHub(
        new LeagueHubSpec(
            "bundesliga",
            "football",
            "Bundesliga",
            "德甲",
            "Bundesliga AI Predictions & Goal Line Analytics | Tianwen",
            "今日德甲 AI 预测与大小球泊松量化分析 | 天问体育",
            "German Bundesliga quantitative match projections, totals & handicap confidence scores, and settled audit records.",
            "德甲赛事赛前 AI 置信度评级、泊松进球推演与完场实盘复盘汇总。",
            List.of("德甲", "德国甲级联赛", "BUNDESLIGA")));
    addHub(
        new LeagueHubSpec(
            "nba",
            "basketball",
            "NBA",
            "NBA",
            "NBA AI Predictions, Spreads & Totals Analytics | Tianwen",
            "今日 NBA 篮球 AI 预测 · 让分与大小分量化模型 | 天问体育",
            "Daily NBA quantitative spread, moneyline, and totals projections with standardized 0–100 AI confidence ratings and verified track records.",
            "覆盖 NBA 常规赛与季后赛的赛前量化评分、让分与大小分模型信号及透明结算账本。",
            List.of("NBA", "美职篮")));
  }

  private static void addHub(LeagueHubSpec spec) {
    LEAGUE_HUBS.add(spec);
    LEAGUE_HUB_BY_SLUG.put(spec.slug(), spec);
  }

  public static List<LeagueHubSpec> getLeagueHubs() {
    return Collections.unmodifiableList(LEAGUE_HUBS);
  }

  public static LeagueHubSpec findLeagueHub(String slug) {
    if (slug == null) return null;
    return LEAGUE_HUB_BY_SLUG.get(slug.trim().toLowerCase(Locale.ROOT));
  }

  public static boolean matchesLeagueHub(String rawLeague, LeagueHubSpec hub) {
    if (rawLeague == null || hub == null) return false;
    String upper = rawLeague.trim().toUpperCase(Locale.ROOT);
    if (upper.isEmpty()) return false;
    for (String alias : hub.matchAliases()) {
      if (upper.contains(alias.toUpperCase(Locale.ROOT))) {
        return true;
      }
    }
    return false;
  }

  public static String resolveLeagueSlug(String rawLeague) {
    if (rawLeague == null || rawLeague.isBlank()) return "";
    for (LeagueHubSpec hub : LEAGUE_HUBS) {
      if (matchesLeagueHub(rawLeague, hub)) {
        return hub.slug();
      }
    }
    return "";
  }

  public static boolean containsCjk(String s) {
    return s != null && CJK_PATTERN.matcher(s).find();
  }

  public static boolean isBasketballRow(Map<String, Object> row) {
    if (row == null) return false;
    String sp = str(row.get("sport")).toLowerCase(Locale.ROOT);
    if (sp.contains("basket") || "nba".equals(sp) || "2".equals(sp)) return true;
    String lg = str(row.get("league_name")).toUpperCase(Locale.ROOT);
    if (lg.contains("NBA") || lg.contains("CBA") || lg.contains("WNBA") || lg.contains("篮") || lg.contains("EUROLI")) {
      return true;
    }
    String mkt = str(row.get("market"));
    return mkt.contains("让分") || mkt.contains("大小分");
  }

  /**
   * 判定该场赛事是否属于主流可收录赛程（过滤青年赛、大学赛、友谊赛与低级别冷门联赛）。
   *
   * @param row 赛事推荐记录
   * @return {@code true} 表示纳入 Sitemap 与公开聚合页；{@code false} 表示详情页加 {@code noindex, follow}
   */
  public static boolean isIndexableFixture(Map<String, Object> row) {
    if (row == null || row.isEmpty()) return false;
    String home = str(row.get("home_team")).trim();
    String away = str(row.get("guest_team")).trim();
    String league = str(row.get("league_name")).trim();
    if (home.isEmpty() || "-".equals(home) || away.isEmpty() || "-".equals(away)) {
      return false;
    }
    if (league.isEmpty() || "-".equals(league)) {
      return false;
    }
    String combinedUpper = (league + " " + home + " " + away).toUpperCase(Locale.ROOT);
    for (String bad : NON_INDEXABLE_TOKENS) {
      if (combinedUpper.contains(bad.toUpperCase(Locale.ROOT))) {
        return false;
      }
    }
    String leagueUpper = league.toUpperCase(Locale.ROOT);
    for (String ok : INDEXABLE_LEAGUE_KEYWORDS) {
      if (leagueUpper.contains(ok)) {
        return true;
      }
    }
    return false;
  }

  /**
   * 将中文联赛名称转换为规范英文名称，确保返回字符串不含任何中文字符。
   *
   * @param rawLeague 原始联赛名称
   * @return 英文联赛名称
   */
  public static String translateLeague(String rawLeague) {
    String clean = str(rawLeague).trim();
    if (clean.isEmpty() || "-".equals(clean)) return "Featured League";
    if (!containsCjk(clean)) return clean;

    String exact = LEAGUE_DICT.get(clean);
    if (exact != null && !containsCjk(exact)) return exact;

    for (LeagueHubSpec hub : LEAGUE_HUBS) {
      if (matchesLeagueHub(clean, hub)) {
        return hub.enName();
      }
    }
    String fallback = romanizeChineseFallback(clean, "League");
    return fallback.isEmpty() ? "International League" : fallback;
  }

  /**
   * 将中文球队名称转换为规范英文名称（按球类消歧并保证零中文兜底）。
   *
   * @param rawTeam 原始球队名称
   * @param isBasket 是否为篮球赛事
   * @return 纯英文或 ASCII 队名
   */
  public static String translateTeam(String rawTeam, boolean isBasket) {
    String clean = str(rawTeam).trim();
    if (clean.isEmpty() || "-".equals(clean)) return "Team";

    boolean neutral = clean.endsWith("(中)") || clean.endsWith("（中）");
    String base = clean.replaceAll("[（(]中[)）]$", "").trim();

    String en = null;
    if (isBasket) {
      en = NBA_TEAM_DICT.get(base);
    }
    if (en == null) {
      en = TEAM_DICT.get(base);
    }
    if (en == null && !isBasket) {
      en = NBA_TEAM_DICT.get(base);
    }
    if (en == null) {
      String stripped = base.replaceAll("(足球俱乐部|俱乐部|足球会|体育会|FC)$", "").trim();
      if (!stripped.isEmpty()) {
        en = TEAM_DICT.get(stripped);
      }
    }
    if (en == null) {
      en = containsCjk(base) ? romanizeChineseFallback(base, "") : base;
    }
    if (containsCjk(en)) {
      en = romanizeChineseFallback(en, "");
    }
    en = en.trim();
    if (en.isEmpty()) en = "Club";
    return neutral ? en + " (N)" : en;
  }

  public static String translateMarket(String rawMarket, boolean en) {
    String m = str(rawMarket).trim();
    if (!en) return m;
    switch (m) {
      case "亚盘":
      case "让球":
        return "Asian Handicap";
      case "大小球":
        return "Over/Under";
      case "欧赔":
      case "胜平负":
        return "1X2 Moneyline";
      case "胜负":
        return "Moneyline";
      case "让分":
        return "Spread";
      case "大小分":
        return "Totals";
      case "角球":
        return "Corners";
      case "即时盘":
        return "Live";
      case "滚球":
        return "In-Play";
      case "赛前":
        return "Pre-Match";
      case "早盘":
        return "Early";
      default:
        return containsCjk(m) ? "Match Market" : m;
    }
  }

  /**
   * 翻译推荐方向与盘口为纯英文或保留中文表达。
   *
   * @param rawDir 原始推荐方向（如 主胜/客胜/小球/大分/主胜盘）
   * @param handicap 盘口字符串（可空）
   * @param en 是否输出英文
   * @return 标准化推荐方向文案
   */
  public static String translateDirection(String rawDir, String handicap, boolean en) {
    String d = str(rawDir).trim();
    String h = str(handicap).trim();
    if (!en) {
      if (d.isEmpty()) return "-";
      return h.isEmpty() ? d : d + " (" + h + ")";
    }
    String mapped;
    switch (d) {
      case "主胜":
        mapped = "Home Win";
        break;
      case "客胜":
      case "主负":
        mapped = "Away Win";
        break;
      case "主胜盘":
        mapped = "Home";
        break;
      case "客胜盘":
      case "主负盘":
        mapped = "Away";
        break;
      case "平":
      case "平局":
        mapped = "Draw";
        break;
      case "大":
      case "大球":
      case "大分":
        mapped = "Over";
        break;
      case "小":
      case "小球":
      case "小分":
        mapped = "Under";
        break;
      case "解锁后查看":
        return "Unlock to View";
      default:
        mapped = containsCjk(d) ? "Model Pick" : (d.isEmpty() ? "-" : d);
        break;
    }
    return h.isEmpty() ? mapped : mapped + " (" + h + ")";
  }

  /**
   * 生成带英文对阵名的语义化单场 URL Slug（格式 {@code home-vs-away-id}）。
   *
   * @param homeEn 主队英文名
   * @param awayEn 客队英文名
   * @param recId 推荐主键编号
   * @return 规范化小写 Slug
   */
  public static String buildMatchSeoSlug(String homeEn, String awayEn, String recId) {
    String id = str(recId).trim();
    String h = slugPart(homeEn, 28);
    String a = slugPart(awayEn, 28);
    if (h.isEmpty()) h = "home";
    if (a.isEmpty()) a = "away";
    if (id.isEmpty()) return h + "-vs-" + a;
    return h + "-vs-" + a + "-" + id;
  }

  /**
   * 从语义化路径段或纯数字旧路径段中提取真实推荐 ID。
   *
   * @param rawPathSegment 路径参数
   * @return 提取出的推荐 ID
   */
  public static String extractRecIdFromSlug(String rawPathSegment) {
    String clean = str(rawPathSegment).trim();
    if (clean.isEmpty()) return "";
    Matcher syn = SYNTHETIC_ID_IN_SLUG.matcher(clean);
    if (syn.matches()) {
      return syn.group(1);
    }
    Matcher num = NUMERIC_ID_IN_SLUG.matcher(clean);
    if (num.matches()) {
      return num.group(1);
    }
    return clean;
  }

  /**
   * 为推荐或复盘记录就地注入英文对阵、联赛与 SEO 元字段。
   *
   * @param row 接口或 SEO 控制器使用的记录 Map
   */
  public static void enrichBilingualFields(Map<String, Object> row) {
    if (row == null || row.isEmpty()) return;
    boolean basket = isBasketballRow(row);
    String homeEn = translateTeam(str(row.get("home_team")), basket);
    String awayEn = translateTeam(str(row.get("guest_team")), basket);
    String leagueRaw = str(row.get("league_name"));
    String leagueEn = translateLeague(leagueRaw);
    String id = str(row.get("id")).trim();
    row.put("home_team_en", homeEn);
    row.put("guest_team_en", awayEn);
    row.put("league_name_en", leagueEn);
    row.put("seo_slug", buildMatchSeoSlug(homeEn, awayEn, id));
    row.put("league_slug", resolveLeagueSlug(leagueRaw));
    row.put("indexable", isIndexableFixture(row));
  }

  private static String slugPart(String raw, int maxLen) {
    String s = str(raw).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
    s = s.replaceAll("^-+|-+$", "").replaceAll("-{2,}", "-");
    if (s.length() > maxLen) {
      s = s.substring(0, maxLen).replaceAll("-+$", "");
    }
    return s;
  }

  private static String romanizeChineseFallback(String text, String defaultWord) {
    String s =
        text.replace("足球俱乐部", " FC ")
            .replace("足球会", " FC ")
            .replace("俱乐部", " FC ")
            .replace("体育会", " Athletic ")
            .replace("大学体育", " Univ. ")
            .replace("体育大学", " Univ. ")
            .replace("学院大学", " Univ. ")
            .replace("大学", " Univ. ")
            .replace("青年队", " Youth ")
            .replace("预备队", " Reserves ")
            .replace("女足", " Women ")
            .replace("联队", " United ")
            .replace("联合", " United ");
    if (s.endsWith("联")) s = s.substring(0, s.length() - 1) + " United";
    if (s.endsWith("城")) s = s.substring(0, s.length() - 1) + " City";

    StringBuilder out = new StringBuilder();
    StringBuilder token = new StringBuilder();
    for (int i = 0; i < s.length(); i++) {
      char ch = s.charAt(i);
      if (ch >= '\u4e00' && ch <= '\u9fff') {
        String syl = HANZI_SYLLABLE.get(String.valueOf(ch));
        if (syl != null && !syl.isEmpty()) {
          if (syl.equals("united") || syl.equals("city") || syl.equals("new") || syl.equals("saint")
              || syl.equals("red") || syl.equals("royal") || syl.equals("south") || syl.equals("west")
              || syl.equals("world") || syl.equals("star") || syl.equals("lion")) {
            flushToken(out, token);
            appendWord(out, capitalize(syl));
          } else {
            token.append(syl);
          }
        }
      } else if (Character.isLetterOrDigit(ch)) {
        token.append(ch);
      } else {
        flushToken(out, token);
      }
    }
    flushToken(out, token);
    String res = out.toString().trim().replaceAll("\\s{2,}", " ");
    return res.isEmpty() ? defaultWord : res;
  }

  private static void flushToken(StringBuilder out, StringBuilder token) {
    if (token.length() == 0) return;
    appendWord(out, capitalize(token.toString()));
    token.setLength(0);
  }

  private static void appendWord(StringBuilder out, String word) {
    if (word.isEmpty()) return;
    if (out.length() > 0) out.append(' ');
    out.append(word);
  }

  private static String capitalize(String s) {
    if (s == null || s.isEmpty()) return "";
    if (s.equalsIgnoreCase("fc") || s.equalsIgnoreCase("sc") || s.equalsIgnoreCase("u21")
        || s.equalsIgnoreCase("u20") || s.equalsIgnoreCase("u19") || s.equalsIgnoreCase("u23")) {
      return s.toUpperCase(Locale.ROOT);
    }
    return Character.toUpperCase(s.charAt(0)) + s.substring(1);
  }

  private static String str(Object o) {
    return o == null ? "" : String.valueOf(o);
  }

  /** 常青核心联赛专页配置描述对象。 */
  public record LeagueHubSpec(
      String slug,
      String sport,
      String enName,
      String zhName,
      String enTitle,
      String zhTitle,
      String enDesc,
      String zhDesc,
      List<String> matchAliases) {}
}
