package com.ruoyi.web.controller.tianwen;

import com.ruoyi.tianwen.util.TianwenSportsDict.LeagueHubSpec;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 天问体育公开 SEO 页面 6 语种国际化辅助类（en / zh / es / ja / ko / pt）。
 *
 * <p>集中维护 6 语种元数据、彩色圆角国旗内联 SVG、hreflang/Sitemap 多语种链接生成器，
 * 以及全部界面文案、标题、描述、状态标签与量化方法说明的多语种字典。非中文语种缺失键默认回退英文，
 * 确保非中文页面不混入中文字符。
 */
public final class TianwenSeoI18n {

  /** 单个语种的 SEO 路由、HTML 语言标签与国旗 SVG 规格。 */
  public static final class LangSpec {
    private final String code;
    private final String nativeName;
    private final String shortTag;
    private final String htmlLang;
    private final String hreflang;
    private final String pathPrefix;
    private final String flagSvg;
    private final String chatLocale;

    /**
     * 构造语种规格对象。
     *
     * @param code 内部语种代码（en/zh/es/ja/ko/pt）
     * @param nativeName 语种原生名称（展示在语言切换器中）
     * @param shortTag 简短两位大写代码标签
     * @param htmlLang HTML 文档根元素 lang 属性值
     * @param hreflang Google SEO hreflang 属性值
     * @param pathPrefix 公开 SEO 路由前缀（英文为空串，其余为 /zh、/es 等）
     * @param flagSvg 内联彩色圆角国旗 SVG 片段
     * @param chatLocale 客服组件语言区域码
     */
    public LangSpec(
        String code,
        String nativeName,
        String shortTag,
        String htmlLang,
        String hreflang,
        String pathPrefix,
        String flagSvg,
        String chatLocale) {
      this.code = code;
      this.nativeName = nativeName;
      this.shortTag = shortTag;
      this.htmlLang = htmlLang;
      this.hreflang = hreflang;
      this.pathPrefix = pathPrefix;
      this.flagSvg = flagSvg;
      this.chatLocale = chatLocale;
    }

    public String code() {
      return code;
    }

    public String nativeName() {
      return nativeName;
    }

    public String shortTag() {
      return shortTag;
    }

    public String htmlLang() {
      return htmlLang;
    }

    public String hreflang() {
      return hreflang;
    }

    public String pathPrefix() {
      return pathPrefix;
    }

    public String flagSvg() {
      return flagSvg;
    }

    public String chatLocale() {
      return chatLocale;
    }
  }

  /** 内联彩色圆角中国国旗 SVG。 */
  public static final String FLAG_CN =
      "<svg class=\"ks-lang-flag\" viewBox=\"0 0 24 18\" aria-hidden=\"true\"><rect width=\"24\" height=\"18\" rx=\"2.5\" fill=\"#DE2910\"/><g fill=\"#FFDE00\"><polygon points=\"5.2,2.8 5.85,4.8 7.95,4.8 6.25,6.05 6.9,8.05 5.2,6.8 3.5,8.05 4.15,6.05 2.45,4.8 4.55,4.8\"/><circle cx=\"9.6\" cy=\"2.6\" r=\"0.8\"/><circle cx=\"11.1\" cy=\"4.3\" r=\"0.8\"/><circle cx=\"11.1\" cy=\"6.6\" r=\"0.8\"/><circle cx=\"9.6\" cy=\"8.3\" r=\"0.8\"/></g></svg>";

  /** 内联彩色圆角美国国旗 SVG。 */
  public static final String FLAG_US =
      "<svg class=\"ks-lang-flag\" viewBox=\"0 0 24 18\" aria-hidden=\"true\"><rect width=\"24\" height=\"18\" rx=\"2.5\" fill=\"#FFFFFF\"/><g fill=\"#B22234\"><rect y=\"0\" width=\"24\" height=\"1.5\"/><rect y=\"2.8\" width=\"24\" height=\"1.4\"/><rect y=\"5.6\" width=\"24\" height=\"1.4\"/><rect y=\"8.4\" width=\"24\" height=\"1.4\"/><rect y=\"11.2\" width=\"24\" height=\"1.4\"/><rect y=\"14.0\" width=\"24\" height=\"1.4\"/><rect y=\"16.6\" width=\"24\" height=\"1.4\"/></g><rect width=\"10.8\" height=\"9.8\" rx=\"1.2\" fill=\"#3C3B6E\"/><g fill=\"#FFFFFF\"><circle cx=\"2.2\" cy=\"2.1\" r=\"0.65\"/><circle cx=\"4.6\" cy=\"2.1\" r=\"0.65\"/><circle cx=\"7.0\" cy=\"2.1\" r=\"0.65\"/><circle cx=\"9.2\" cy=\"2.1\" r=\"0.65\"/><circle cx=\"3.4\" cy=\"4.0\" r=\"0.65\"/><circle cx=\"5.8\" cy=\"4.0\" r=\"0.65\"/><circle cx=\"8.1\" cy=\"4.0\" r=\"0.65\"/><circle cx=\"2.2\" cy=\"5.9\" r=\"0.65\"/><circle cx=\"4.6\" cy=\"5.9\" r=\"0.65\"/><circle cx=\"7.0\" cy=\"5.9\" r=\"0.65\"/><circle cx=\"9.2\" cy=\"5.9\" r=\"0.65\"/><circle cx=\"3.4\" cy=\"7.8\" r=\"0.65\"/><circle cx=\"5.8\" cy=\"7.8\" r=\"0.65\"/><circle cx=\"8.1\" cy=\"7.8\" r=\"0.65\"/></g></svg>";

  /** 内联彩色圆角西班牙国旗 SVG。 */
  public static final String FLAG_ES =
      "<svg class=\"ks-lang-flag\" viewBox=\"0 0 24 18\" aria-hidden=\"true\"><rect width=\"24\" height=\"18\" rx=\"2.5\" fill=\"#AA151B\"/><rect y=\"4.5\" width=\"24\" height=\"9\" fill=\"#F1BF00\"/><rect x=\"5\" y=\"7\" width=\"3\" height=\"4\" rx=\"0.8\" fill=\"#AA151B\"/></svg>";

  /** 内联彩色圆角日本国旗 SVG。 */
  public static final String FLAG_JA =
      "<svg class=\"ks-lang-flag\" viewBox=\"0 0 24 18\" aria-hidden=\"true\"><rect width=\"24\" height=\"18\" rx=\"2.5\" fill=\"#FFFFFF\"/><circle cx=\"12\" cy=\"9\" r=\"4.8\" fill=\"#BC002D\"/></svg>";

  /** 内联彩色圆角韩国国旗 SVG。 */
  public static final String FLAG_KO =
      "<svg class=\"ks-lang-flag\" viewBox=\"0 0 24 18\" aria-hidden=\"true\"><rect width=\"24\" height=\"18\" rx=\"2.5\" fill=\"#FFFFFF\"/><circle cx=\"12\" cy=\"9\" r=\"4.2\" fill=\"#CD2E3A\"/><path d=\"M7.8,9 A4.2,4.2 0 0,0 16.2,9 A2.1,2.1 0 0,0 12,9 A2.1,2.1 0 0,1 7.8,9 Z\" fill=\"#0047A0\"/><g stroke=\"#111827\" stroke-width=\"1\" stroke-linecap=\"round\"><line x1=\"4\" y1=\"3.8\" x2=\"6.6\" y2=\"5.4\"/><line x1=\"3.3\" y1=\"5.2\" x2=\"5.9\" y2=\"6.8\"/><line x1=\"17.4\" y1=\"5.4\" x2=\"20\" y2=\"3.8\"/><line x1=\"18.1\" y1=\"6.8\" x2=\"20.7\" y2=\"5.2\"/><line x1=\"3.3\" y1=\"12.8\" x2=\"5.9\" y2=\"11.2\"/><line x1=\"4\" y1=\"14.2\" x2=\"6.6\" y2=\"12.6\"/><line x1=\"18.1\" y1=\"11.2\" x2=\"20.7\" y2=\"12.8\"/><line x1=\"17.4\" y1=\"12.6\" x2=\"20\" y2=\"14.2\"/></g></svg>";

  /** 内联彩色圆角巴西国旗 SVG（用于葡萄牙语选项）。 */
  public static final String FLAG_PT =
      "<svg class=\"ks-lang-flag\" viewBox=\"0 0 24 18\" aria-hidden=\"true\"><rect width=\"24\" height=\"18\" rx=\"2.5\" fill=\"#009C3B\"/><polygon points=\"12,2.4 21.2,9 12,15.6 2.8,9\" fill=\"#FFDF00\"/><circle cx=\"12\" cy=\"9\" r=\"3.4\" fill=\"#002776\"/><path d=\"M8.9,8.4 Q12,7.2 15.1,9.5\" fill=\"none\" stroke=\"#FFFFFF\" stroke-width=\"0.9\"/></svg>";

  private static final List<LangSpec> ALL_SPECS =
      List.of(
          new LangSpec("en", "English", "EN", "en", "en", "", FLAG_US, "en"),
          new LangSpec("zh", "简体中文", "ZH", "zh-CN", "zh-CN", "/zh", FLAG_CN, "zh-CN"),
          new LangSpec("es", "Español", "ES", "es", "es", "/es", FLAG_ES, "es"),
          new LangSpec("ja", "日本語", "JA", "ja", "ja", "/ja", FLAG_JA, "ja"),
          new LangSpec("ko", "한국어", "KO", "ko", "ko", "/ko", FLAG_KO, "ko"),
          new LangSpec("pt", "Português", "PT", "pt-BR", "pt-BR", "/pt", FLAG_PT, "pt-BR"));

  private static final Map<String, LangSpec> SPEC_MAP;
  private static final Map<String, Map<String, String>> DICT = new LinkedHashMap<>();
  private static final Map<String, Map<String, String>> LEAGUE_NAMES = new LinkedHashMap<>();

  static {
    Map<String, LangSpec> sm = new LinkedHashMap<>();
    for (LangSpec s : ALL_SPECS) {
      sm.put(s.code(), s);
    }
    SPEC_MAP = Collections.unmodifiableMap(sm);

    // 6 evergreen league names across 6 languages
    putLeague("premier-league", "Premier League", "英超", "Premier League", "プレミアリーグ", "프리미어리그", "Premier League");
    putLeague("champions-league", "Champions League", "欧冠", "Champions League", "チャンピオンズリーグ", "챔피언스리그", "Liga dos Campeões");
    putLeague("la-liga", "La Liga", "西甲", "La Liga", "ラ・リーガ", "라리가", "La Liga");
    putLeague("serie-a", "Serie A", "意甲", "Serie A", "セリエA", "세리에 A", "Serie A");
    putLeague("bundesliga", "Bundesliga", "德甲", "Bundesliga", "ブンデスリーガ", "분데스리가", "Bundesliga");
    putLeague("nba", "NBA", "NBA", "NBA", "NBA", "NBA", "NBA");

    // Brand & navigation
    put("brand.name",
        "Tianwen Sports AI",
        "天问体育 AI",
        "Tianwen Sports AI",
        "Tianwen Sports AI",
        "Tianwen Sports AI",
        "Tianwen Sports AI");
    put("nav.methodology",
        "Methodology",
        "统计方法",
        "Metodología",
        "分析手法",
        "분석 방법론",
        "Metodologia");
    put("nav.app",
        "Interactive App",
        "进入 H5 应用",
        "App Interactiva",
        "Webアプリを開く",
        "웹 앱 열기",
        "App Interativo");
    put("nav.suite",
        "KitSpry Suite",
        "企业产品官网",
        "Suite KitSpry",
        "KitSpry 製品群",
        "KitSpry 제품군",
        "Suíte KitSpry");
    put("nav.switchLang",
        "Switch language",
        "切换界面语言",
        "Cambiar idioma",
        "言語を切り替え",
        "언어 전환",
        "Mudar idioma");
    put("nav.allSports",
        "All Sports",
        "全部赛事",
        "Todos los deportes",
        "全競技",
        "전체 종목",
        "Todos os esportes");
    put("nav.football",
        "Football",
        "足球预测",
        "Fútbol",
        "サッカー予測",
        "축구 예측",
        "Futebol");
    put("nav.basketball",
        "Basketball / NBA",
        "篮球 / NBA",
        "Baloncesto / NBA",
        "バスケ / NBA",
        "농구 / NBA",
        "Basquete / NBA");
    put("nav.trackRecord",
        "30D Track Record",
        "30日核验战绩",
        "Historial 30D",
        "30日間実績",
        "30일 검증 기록",
        "Histórico 30D");
    put("nav.allPredictions",
        "All Predictions",
        "赛事预测汇总",
        "Todas las predicciones",
        "全試合予測",
        "전체 경기 예측",
        "Todas as previsões");

    // Hub: all
    put("hub.all.title",
        "Tianwen Sports AI — Football & NBA Quantitative Match Analytics",
        "天问体育 AI — 足球与篮球双模型赛事量化分析平台",
        "Tianwen Sports AI — Análisis Cuantitativo de Fútbol y NBA",
        "Tianwen Sports AI — サッカー・NBA デュアルAI定量試合分析",
        "Tianwen Sports AI — 축구 및 NBA 듀얼 AI 정량 경기 분석",
        "Tianwen Sports AI — Análise Quantitativa de Futebol e NBA");
    put("hub.all.desc",
        "Quantitative sports analytics platform combining Poisson score modeling, market line velocity, and transparent 30-day verified track records for Football & Basketball.",
        "面向足球与篮球赛事的 AI 双引擎量化分析平台，提供 0–100 置信度评分、泊松比分推演与近 30 日透明实盘核验账本。",
        "Plataforma de análisis deportivo cuantitativo que combina modelado Poisson, velocidad de cuotas e historial verificado de 30 días para Fútbol y Baloncesto.",
        "ポアソン得点モデル、オッズ変動速度、30日間の検証済み実績を組み合わせたサッカー・バスケットボール向けAI定量分析プラットフォーム。",
        "푸아송 득점 모델, 배당 변동 속도, 30일 검증 기록을 결합한 축구 및 농구 듀얼 AI 정량 분석 플랫폼입니다.",
        "Plataforma de análise esportiva quantitativa combinando modelagem de Poisson, velocidade de mercado e histórico verificado de 30 dias para Futebol e Basquete.");
    put("hub.all.h1",
        "Quantitative Sports Intelligence & Verified Match Ledger",
        "足篮双引擎 AI 赛事量化分析与公开核验账本",
        "Inteligencia Deportiva Cuantitativa y Registro Verificado",
        "AI 定量スポーツ分析・検証済み試合台帳",
        "정량 스포츠 AI 인텔리전스 및 검증 경기 원장",
        "Inteligência Esportiva Quantitativa e Registro Verificado");
    put("hub.all.lead",
        "Powered by Jiebao & Nami quantitative engines on KitSpry Cloud. Browse upcoming fixtures, inspect openly unlocked settled match reports, or launch the interactive mobile web app.",
        "搭载捷报与纳米双量化模型引擎。下方实时同步待开赛高分赛程与已完场公开复盘明细，亦可一键进入交互式 H5 端或洽谈白标部署合作。",
        "Impulsado por los motores cuantitativos Jiebao y Nami en KitSpry Cloud. Explore próximos partidos, revise informes finalizados verificados o abra la aplicación web interactiva.",
        "KitSpry Cloud 上の Jiebao・Nami デュアル定量エンジンを搭載。注目の開催前試合や公開済みの結果検証レポートを閲覧し、インタラクティブWebアプリを起動できます。",
        "KitSpry Cloud 기반 Jiebao 및 Nami 듀얼 정량 엔진으로 구동됩니다. 예정 경기와 공개 검증된 종료 경기 리포트를 확인하거나 인터랙티브 웹 앱을 실행하세요.",
        "Equipado com os motores quantitativos Jiebao e Nami na KitSpry Cloud. Explore próximos jogos, confira relatórios encerrados verificados ou abra o app web interativo.");

    // Hub: football
    put("hub.football.title",
        "Football AI Predictions & Poisson Match Analytics | Tianwen Sports",
        "今日足球 AI 预测 · 泊松赛前数据分析与实盘复盘 | 天问体育",
        "Predicciones de Fútbol con IA y Análisis Poisson | Tianwen Sports",
        "サッカーAI予測・ポアソン試合定量分析と検証実績 | Tianwen Sports",
        "축구 AI 예측 · 푸아송 경기 정량 분석 및 검증 기록 | Tianwen Sports",
        "Previsões de Futebol com IA e Análise Poisson | Tianwen Sports");
    put("hub.football.desc",
        "Daily quantitative football match projections powered by dual AI models (Jiebao & Nami), featuring confidence ratings, Poisson goal probabilities, and verified settled records.",
        "聚合英超、欧冠、西甲、意甲等全球足球赛事双引擎 AI 量化评分、泊松比分参考与已完场透明复盘账本。",
        "Proyecciones diarias cuantitativas de fútbol con modelos duales de IA (Jiebao y Nami), índices de confianza, probabilidades Poisson y resultados verificados.",
        "プレミアリーグ、欧州CL、ラ・リーガ、セリエAなど世界のサッカー試合をデュアルAIモデルで定量評価。ポアソン得点確率と検証済み結果を公開。",
        "프리미어리그, 챔피언스리그, 라리가, 세리에 A 등 글로벌 축구 경기의 듀얼 AI 신뢰도 지수, 푸아송 득점 확률 및 검증 기록을 제공합니다.",
        "Projeções quantitativas diárias de futebol com modelos duplos de IA (Jiebao e Nami), índices de confiança, probabilidades Poisson e resultados verificados.");
    put("hub.football.h1",
        "Football Quantitative AI Projections",
        "足球赛事 AI 量化预测与实盘复盘",
        "Proyecciones Cuantitativas de Fútbol con IA",
        "サッカー試合 AI 定量予測・検証アーカイブ",
        "축구 경기 AI 정량 예측 및 검증 리포트",
        "Projeções Quantitativas de Futebol com IA");
    put("hub.football.lead",
        "Dual-engine pre-match fundamentals (Jiebao AI) and market momentum tracking (Nami AI). Upcoming high-confidence signals are updated hourly; settled fixtures are unlocked openly for full verification.",
        "融合捷报基本面模型与纳米高频盘赔动量模型。未开赛高分场次实时更新，已完场赛事自动公开赛前推荐方向与真实命中结果。",
        "Fundamentales previos al partido (Jiebao AI) y seguimiento del impulso de mercado (Nami AI). Señales actualizadas cada hora; partidos finalizados desbloqueados para auditoría.",
        "試合前ファンダメンタル分析（Jiebao AI）と市場モメンタム追跡（Nami AI）を融合。高信頼度シグナルを毎時更新し、終了試合は完全公開で検証できます。",
        "경기 전 펀더멘털 모델(Jiebao AI)과 배당 모멘텀 모델(Nami AI)을 결합했습니다. 고신뢰도 시그널은 매시간 갱신되며 종료 경기는 투명하게 공개됩니다.",
        "Fundamentos pré-jogo (Jiebao AI) combinados com momento de mercado (Nami AI). Sinais atualizados a cada hora e jogos encerrados desbloqueados para verificação.");

    // Hub: basketball
    put("hub.basketball.title",
        "NBA & Basketball AI Predictions & Quantitative Picks | Tianwen Sports",
        "今日篮球与 NBA 赛事 AI 预测 · 量化评分与历史战绩 | 天问体育",
        "Predicciones NBA y Baloncesto con IA | Tianwen Sports",
        "NBA・バスケットボール AI 定量予測と検証実績 | Tianwen Sports",
        "NBA 및 농구 AI 예측 · 정량 지수 및 검증 기록 | Tianwen Sports",
        "Previsões de NBA e Basquete com IA | Tianwen Sports");
    put("hub.basketball.desc",
        "Quantitative NBA and global basketball pre-match projections, spread & totals confidence ratings, and transparent post-game verification.",
        "覆盖 NBA 及主流篮球联赛的赛前量化置信度评分、让分与大小分模型推演及完场公开核验记录。",
        "Proyecciones cuantitativas de NBA y baloncesto global, índices de confianza en hándicap y totales, y verificación transparente tras el partido.",
        "NBAおよび主要バスケットボールリーグの試合前AI信頼度スコア、スプレッド・合計得点モデル、試合後の公開検証ログを提供。",
        "NBA 및 주요 농구 리그의 경기 전 AI 신뢰도 점수, 핸디캡·오버/언더 모델 분석 및 종료 후 공개 검증 기록을 제공합니다.",
        "Projeções quantitativas para NBA e basquete mundial, índices de confiança em handicap e totais, e verificação transparente pós-jogo.");
    put("hub.basketball.h1",
        "NBA & Basketball Quantitative Analytics",
        "篮球与 NBA 赛事 AI 量化分析",
        "Análisis Cuantitativo de NBA y Baloncesto",
        "NBA・バスケットボール AI 定量分析",
        "NBA 및 농구 AI 정량 분석",
        "Análise Quantitativa de NBA e Basquete");
    put("hub.basketball.lead",
        "Standardized 0–100 AI confidence scoring across moneyline, spread, and totals markets, backed by auditable historical settlement data.",
        "提供统一的 0–100 分 AI 置信度评级，覆盖胜负、让分与大小分多维信号，历史结算全量公开可查。",
        "Puntuación estandarizada de confianza IA de 0 a 100 en ganador, hándicap y totales, respaldada por datos históricos auditables.",
        "勝敗・ハンディキャップ・合計得点市場を 0–100 の統一AI信頼度スコアで評価し、監査可能な過去の確定データで裏付けています。",
        "승패, 핸디캡, 오버/언더 시장을 0–100 통합 AI 신뢰도 지수로 평가하며 감사 가능한 과거 정산 데이터로 뒷받침합니다.",
        "Pontuação padronizada de confiança IA de 0 a 100 em vencedor, handicap e totais, respaldada por dados históricos auditáveis.");

    // Hub: record
    put("hub.record.title",
        "30-Day Verified AI Sports Track Record & Model Audit | Tianwen Sports",
        "近 30 日 AI 实盘核验战绩与双模型准确率审计 | 天问体育",
        "Historial Verificado de 30 Días y Auditoría de Modelos | Tianwen Sports",
        "過去30日間 AI 検証済み実績・デュアルモデル監査 | Tianwen Sports",
        "최근 30일 검증된 AI 스포츠 기록 및 모델 감사 | Tianwen Sports",
        "Histórico Verificado de 30 Dias e Auditoria de Modelos | Tianwen Sports");
    put("hub.record.desc",
        "Transparent 30-day win/loss/push audit of Tianwen Sports 90+ rated pre-match AI signals across Football and Basketball.",
        "公开透明统计天问体育近 30 日高分（90分+）足篮推荐全赢、半赢、走水与未中明细，不删改任何历史记录。",
        "Auditoría transparente de 30 días de aciertos, fallos y empates de señales IA con puntuación 90+ en Fútbol y Baloncesto.",
        "サッカー・バスケットボールにおけるAIスコア90+の試合前シグナルの過去30日間の的中・引き分け・不的中を改ざんなく公開監査。",
        "축구 및 농구 90점 이상 경기 전 AI 시그널의 최근 30일 적중·무효·미적중 내역을 투명하게 공개 감사합니다.",
        "Auditoria transparente de 30 dias de acertos, erros e empates dos sinais IA com pontuação 90+ em Futebol e Basquete.");
    put("hub.record.h1",
        "30-Day Verified Model Track Record",
        "近 30 日实盘核验战绩与模型审计",
        "Historial Verificado del Modelo (30 Días)",
        "過去30日間の検証済みモデル実績",
        "최근 30일 검증된 모델 적중 기록",
        "Histórico Verificado do Modelo (30 Dias)");
    put("hub.record.lead",
        "Every pre-match and live quantitative signal is timestamped prior to settlement. Review settled outcomes openly below.",
        "所有推荐信号均在赛前或盘中实时入库锁定时间戳，完场后自动对比真实赛果公开核验。",
        "Cada señal cuantitativa queda sellada con marca de tiempo antes del cierre. Revise los resultados liquidados de forma abierta a continuación.",
        "すべての定量シグナルは試合確定前にタイムスタンプ付きでロックされ、終了後に公式結果と照合して公開されます。",
        "모든 정량 시그널은 경기 정산 전 타임스탬프로 잠금 기록되며, 종료 후 실제 결과와 대조하여 공개됩니다.",
        "Cada sinal quantitativo recebe carimbo de data/hora antes da liquidação. Confira os resultados encerrados abertamente abaixo.");

    // Hero badges, buttons, KPIs, tables
    put("hero.badge.hub",
        "Dual Quantitative Engines · Real-Time Match Ledger",
        "捷报 + 纳米双量化引擎 · 赛前锁定透明核验",
        "Motores Cuantitativos Duales · Registro en Tiempo Real",
        "デュアル定量AIエンジン・リアルタイム試合台帳",
        "듀얼 정량 AI 엔진 · 실시간 경기 검증 원장",
        "Motores Quantitativos Duplos · Registro em Tempo Real");
    put("cta.launchApp",
        "Launch Interactive Web App",
        "打开天问交互式 H5 主应用",
        "Abrir App Web Interactiva",
        "インタラクティブ Web アプリを開く",
        "인터랙티브 웹 앱 열기",
        "Abrir App Web Interativo");
    put("cta.whiteLabel",
        "White-Label & API Licensing",
        "系统私有化部署 / 渠道白标合作",
        "Marca Blanca y Licencias API",
        "ホワイトラベル・API 導入相談",
        "화이트라벨 및 API 라이선스",
        "White-Label e Licenciamento API");
    put("kpi.title.30d",
        "30-Day Verified High-Confidence Summary (90+ AI Score)",
        "近 30 日高分模型核验总览（AI 指数 ≥ 90）",
        "Resumen Verificado de 30 Días (Índice IA ≥ 90)",
        "過去30日間 高信頼度モデル検証サマリー（AI指数 ≥ 90）",
        "최근 30일 고신뢰도 모델 검증 요약 (AI 지수 ≥ 90)",
        "Resumo Verificado de 30 Dias (Índice IA ≥ 90)");
    put("kpi.hitRate",
        "30D Verified Hit Rate",
        "近30日高分命中率",
        "Tasa de Acierto (30D)",
        "30日間検証的中率",
        "30일 검증 적중률",
        "Taxa de Acerto (30D)");
    put("kpi.wonSettled",
        "Won / Settled Fixtures",
        "命中场次 / 已结算总场次",
        "Aciertos / Partidos Cerrados",
        "的中数 / 確定試合数",
        "적중 / 정산 완료 경기",
        "Acertos / Jogos Encerrados");
    put("kpi.platformHitRate",
        "30D Platform 90+ Hit Rate",
        "平台近30日高分命中率",
        "Tasa de Acierto 90+ (30D)",
        "プラットフォーム30日間 90+的中率",
        "플랫폼 30일 90+ 적중률",
        "Taxa de Acerto 90+ (30D)");
    put("kpi.wonAllLeagues",
        "Won / Settled (All Leagues)",
        "全网已结算命中场次",
        "Aciertos / Total Ligas",
        "全リーグ的中 / 確定数",
        "전체 리그 적중 / 정산",
        "Acertos / Todas as Ligas");
    put("model.nami",
        "Nami Momentum AI",
        "纳米动量模型",
        "Nami Momentum IA",
        "Nami モメンタムAI",
        "Nami 모멘텀 AI",
        "Nami Momentum IA");
    put("model.jiebao",
        "Jiebao Fundamental AI",
        "捷报基本面模型",
        "Jiebao Fundamental IA",
        "Jiebao ファンダメンタルAI",
        "Jiebao 펀더멘털 AI",
        "Jiebao Fundamental IA");

    put("sec.upcoming",
        "Upcoming Quantitative Fixtures",
        "待开赛焦点量化赛程",
        "Próximos Partidos Cuantitativos",
        "開催予定の注目AI定量試合",
        "예정된 주요 정량 분석 경기",
        "Próximos Jogos Quantitativos");
    put("sec.upcoming.empty",
        "New pre-match model projections are being synchronized. Check settled verification reports below or open the live app.",
        "最新一轮赛前模型数据正在同步中，可先查阅下方已完场公开复盘或进入 H5 查看即时列表。",
        "Sincronizando nuevas proyecciones previas al partido. Revise los informes verificados abajo o abra la app en vivo.",
        "最新の試合前モデル予測を同期中です。下部の確定検証レポートをご覧いただくか、ライブアプリを開いてください。",
        "최신 경기 전 모델 예측을 동기화 중입니다. 아래 검증 완료 리포트를 확인하거나 라이브 앱을 열어보세요.",
        "Novas projeções pré-jogo estão sendo sincronizadas. Confira os relatórios verificados abaixo ou abra o app ao vivo.");
    put("sec.settled",
        "Recently Settled & Openly Verified Match Reports",
        "近期已完场公开复盘档案（免费解锁核验）",
        "Informes Recientes Liquidados y Verificados",
        "最近の確定済み・公開検証試合レポート",
        "최근 종료 및 공개 검증 경기 리포트",
        "Relatórios Recentes Encerrados e Verificados");
    put("sec.settled.empty",
        "No settled match records in current filter.",
        "当前筛选暂无已结算复盘记录。",
        "No hay partidos liquidados en el filtro actual.",
        "現在のフィルターに該当する確定試合はありません。",
        "현재 필터에 해당하는 정산 완료 경기가 없습니다.",
        "Nenhum jogo encerrado encontrado no filtro atual.");

    // Table headers & cells
    put("th.kickoff", "Kickoff", "比赛时间", "Inicio", "開始時刻", "경기 시간", "Início");
    put("th.league", "League", "联赛", "Liga", "リーグ", "리그", "Liga");
    put("th.fixture", "Fixture", "对阵双方", "Partido", "対戦カード", "대진", "Confronto");
    put("th.aiScore", "AI Score", "AI指数", "Índice IA", "AI指数", "AI 지수", "Índice IA");
    put("th.signal", "Signal / Outcome", "模型信号 / 结果", "Señal / Resultado", "シグナル / 結果", "시그널 / 결과", "Sinal / Resultado");
    put("th.report", "Report", "分析详情", "Informe", "詳細", "리포트", "Relatório");
    put("cell.protected",
        "Pre-Match Protected",
        "赛前方向保护中",
        "Protegido Pre-Partido",
        "試合前ロック中",
        "경기 전 보호 중",
        "Protegido Pré-Jogo");
    put("cell.viewReport",
        "View Report",
        "查看详情",
        "Ver Informe",
        "詳細を見る",
        "리포트 보기",
        "Ver Relatório");

    // League hub
    put("league.badge",
        "Evergreen League Hub",
        "常青联赛专页",
        "Centro de Liga",
        "リーグ専門ハブ",
        "리그 전용 허브",
        "Central da Liga");
    put("league.openApp",
        "Open Picks in Web App",
        "在天问 H5 查看实时推荐",
        "Ver Pronósticos en la App",
        "Webアプリで予測を見る",
        "웹 앱에서 픽 보기",
        "Ver Palpites no App Web");
    put("league.auditBtn",
        "Audit & Model Methodology",
        "查看实盘统计方法说明",
        "Auditoría y Metodología",
        "監査・統計手法を見る",
        "감사 및 분석 방법론",
        "Auditoria e Metodologia");
    put("league.upcomingLabel", "Upcoming", "待开赛", "Próximos", "開催予定", "예정 경기", "Próximos");
    put("league.verifiedLabel", "Verified Reports", "公开复盘", "Informes Verificados", "公開検証", "공개 검증", "Relatórios Verificados");
    put("league.upcomingEmpty",
        "No upcoming fixtures are queued in the current window. Review verified historical results below or launch the live app.",
        "当前窗口暂无待开赛场次，可先查阅下方公开历史复盘或进入 H5 应用刷新最新赛程。",
        "No hay próximos partidos en esta ventana. Revise los resultados históricos verificados abajo o abra la app.",
        "現在このリーグの開催予定試合はありません。下部の公開検証履歴をご覧いただくか、アプリを開いてください。",
        "현재 예정된 경기가 없습니다. 아래 공개 검증 기록을 확인하거나 웹 앱에서 최신 일정을 확인하세요.",
        "Nenhum jogo futuro na janela atual. Confira o histórico verificado abaixo ou abra o app ao vivo.");
    put("league.settledEmpty",
        "Historical match archives refresh automatically as fixtures settle.",
        "赛果结算后将自动归档至本专页。",
        "Los archivos históricos se actualizan automáticamente al finalizar los partidos.",
        "試合結果が確定すると履歴アーカイブに自動登録されます。",
        "경기 결과가 정산되면 자동으로 이 페이지에 기록됩니다.",
        "Os arquivos históricos são atualizados automaticamente após o encerramento dos jogos.");

    // Hub deep guide cards & FAQ (boosts /ja/predictions/ and all 6 language hubs)
    put("hub.guide.title",
        "How Dual-Model Quantitative Ratings & Access Plans Work",
        "双引擎量化评分机制与会员权益说明",
        "Cómo funcionan las calificaciones cuantitativas duales y los planes",
        "デュアルAI定量スコアの仕組みと会員プラン",
        "듀얼 AI 정량 평점 구조 및 멤버십 안내",
        "Como funcionam as pontuações quantitativas duais e os planos");
    put("hub.guide.c1.title",
        "Dual AI Models & Poisson Goals",
        "捷报 / 纳米双模型与泊松推演",
        "Modelos Duales de IA y Poisson",
        "デュアルAIモデル＆ポアソン得点推算",
        "듀얼 AI 모델 및 푸아송 득점 확률",
        "Modelos Duais de IA e Probabilidade Poisson");
    put("hub.guide.c1.body",
        "Every fixture is evaluated independently by Jiebao and Nami engines using team attack/defense strength, Poisson goal distributions, and pre-match line movement to produce a 0–100 confidence rating.",
        "每场足球与篮球赛事均由捷报与纳米双引擎独立建模，结合攻防效率、泊松进球分布与赛前盘口变化生成 0–100 置信度评分。",
        "Cada partido es evaluado por los motores Jiebao y Nami combinando fuerza ofensiva/defensiva, distribución de Poisson y movimiento de cuotas previas.",
        "すべてのサッカー・NBA試合を Jiebao・Nami の2つの独立エンジンが分析。攻守データ、ポアソン得点分布、試合前オッズ推移から0〜100の信頼度スコアを算出します。",
        "모든 축구·NBA 경기를 Jiebao와 Nami 듀얼 엔진이 독립 분석하며 공격/수비 지표, 푸아송 득점 분포, 경기 전 배당 흐름으로 0~100 신뢰도 점수를 산출합니다.",
        "Cada jogo é avaliado pelos motores Jiebao e Nami combinando força ofensiva/defensiva, distribuição de Poisson e variação de odds pré-jogo.");
    put("hub.guide.c2.title",
        "Pre-Match Timestamp Lock & 30D Audit",
        "赛前锁定与近 30 日透明核验账本",
        "Bloqueo Pre-Partido y Auditoría de 30 Días",
        "試合前ロックと30日間の透明な公開検証台帳",
        "경기 전 타임스탬프 잠금 및 30일 공개 검증",
        "Trava Pré-Jogo e Auditoria Pública de 30 Dias");
    put("hub.guide.c2.body",
        "All published picks are timestamp-locked prior to kickoff and automatically settled against official final scores. Finished fixtures unlock publicly so anyone can audit raw 30-day hit rates.",
        "所有推荐均在开赛前锁定时间戳，完场后按官方终场比分自动结算并公开归档，任何人均可随时核验近 30 日原始战绩。",
        "Todas las selecciones se bloquean antes del inicio y se liquidan automáticamente con el marcador oficial final para auditoría pública de 30 días.",
        "すべての分析レコードはキックオフ前にタイムスタンプ固定され、試合終了後に公式スコアで自動精算。終了済み試合は一般公開され、直近30日間の的中実績を誰でも検証できます。",
        "모든 분석 기록은 킥오프 전 타임스탬프로 고정되며 경기 종료 후 공식 스코어로 자동 정산되어 최근 30일 적중률을 누구나 검증할 수 있습니다.",
        "Todas as análises são travadas antes do início da partida e liquidadas com o placar oficial, permitindo auditoria pública do histórico de 30 dias.");
    put("hub.guide.c3.title",
        "2 Daily Free Picks & $1.99 72H Pass",
        "每日 2 场公开免费场 & ¥14.4 免注册看球口令",
        "2 Partidos Gratis al Día y Pase 72H de €1.83",
        "毎日2試合無料公開＆登録不要72時間パス(¥302)",
        "매일 2경기 무료 공개 & 비회원 72시간 패스(₩2,786)",
        "2 Jogos Grátis/Dia e Passe 72H por R$11.54");
    put("hub.guide.c3.body",
        "Every day 2 high-confidence fixtures are unlocked openly for everyone to verify model quality. Unlock all remaining matches with a $1.99 72-Hour Pass without registration or flat membership ($9.9/mo, $19.9/qtr, $39.9/yr).",
        "每天自动精选 2 场高信心焦点赛事向全网免费开放量化分析；其余焦点场支持免注册获取 ¥14.4 72 小时观赛通行码，或开通月卡 ¥72 / 季卡 ¥144 / 年卡 ¥289。",
        "Cada día se desbloquean 2 partidos destacados gratis. Desbloquea el resto sin registro con el Pase de 72H (€1.83) o membresía fija (€9.11/mes, €18/trim, €37/año).",
        "毎日2試合の高信頼ピックを無料公開。全試合の閲覧は登録不要の72時間パス（¥302）または定額会員（月額¥1,505 / 四半期¥3,025 / 年額¥6,065）で即開放できます。",
        "매일 고신뢰 2경기를 무료로 공개합니다. 나머지 모든 경기는 회원가입 없는 72시간 패스(₩2,786) 또는 정액 멤버십(월 ₩13,860 / 분기 ₩27,860 / 연 ₩55,860)으로 열람할 수 있습니다.",
        "Todos os dias 2 jogos de alta confiança são abertos gratuitamente. Desbloqueie o restante sem cadastro com o Passe 72H (R$11.54) ou planos (R$57/mês, R$115/trim, R$231/ano).");
    put("hub.faq.title",
        "Frequently Asked Questions",
        "常见问题解答",
        "Preguntas Frecuentes",
        "よくある質問（FAQ）",
        "자주 묻는 질문 (FAQ)",
        "Perguntas Frequentes");
    put("hub.faq.q1",
        "Which football and basketball leagues are covered daily?",
        "每日覆盖哪些足球与篮球联赛？",
        "¿Qué ligas de fútbol y baloncesto se cubren diariamente?",
        "毎日どのサッカー・バスケットボールリーグに対応していますか？",
        "매일 어떤 축구 및 농구 리그를 분석하나요?",
        "Quais ligas de futebol e basquete são cobertas diariamente?");
    put("hub.faq.a1",
        "Tianwen Sports AI tracks major global competitions including the Premier League, UEFA Champions League, La Liga, Serie A, Bundesliga, J1 League, and NBA, refreshing pre-match ratings as odds and lineups update.",
        "天问体育每日跟踪英超、欧冠、西甲、意甲、德甲、日职联及 NBA 等全球主流赛事，随赛前阵容与盘口变动持续刷新评分。",
        "Tianwen Sports AI cubre Premier League, Champions League, La Liga, Serie A, Bundesliga, J1 League y NBA, actualizando las calificaciones según cambian las cuotas.",
        "プレミアリーグ、UEFAチャンピオンズリーグ、ラ・リーガ、セリエA、ブンデスリーガ、Jリーグ、NBAなど世界の主要リーグを毎日カバーし、試合前のオッズ変動に合わせてスコアを更新します。",
        "프리미어리그, UEFA 챔피언스리그, 라리가, 세리에 A, 분데스리가, J리그, NBA 등 주요 글로벌 리그를 매일 분석하며 경기 전 배당 변화에 맞춰 점수를 갱신합니다.",
        "O Tianwen Sports AI cobre Premier League, Champions League, La Liga, Serie A, Bundesliga, J1 League e NBA, atualizando as notas conforme as odds evoluem.");
    put("hub.faq.q2",
        "How can I verify that the 30-day hit rate is genuine?",
        "如何核验近 30 日战绩是否真实？",
        "¿Cómo puedo verificar que la tasa de acierto de 30 días es auténtica?",
        "30日間の的中実績が改ざんされていないことはどう確認できますか？",
        "최근 30일 적중률이 실제 기록인지 어떻게 검증하나요?",
        "Como posso verificar se a taxa de acerto de 30 dias é real?");
    put("hub.faq.a2",
        "Every record in the Settled Archive is locked before kickoff and settled automatically against official match scores. You can open any finished match page above to inspect the timestamp, model score, and final result.",
        "已完场复盘列表中的每条记录均在开赛前锁定时间戳，完场后按官方比分自动结算。点击上方任意已完场赛事即可查验开赛前评分与终场结果。",
        "Cada registro del archivo finalizado se bloquea antes del inicio y se liquida con el resultado oficial. Puede abrir cualquier partido terminado para comprobar la hora y puntuación.",
        "公開検証アーカイブの各レコードは試合開始前にロックされ、終了後の公式結果で自動精算されます。一覧から終了済み試合を開けば、事前スコアと最終結果をそのまま確認できます。",
        "종료 경기 아카이브의 모든 기록은 킥오프 전에 잠금 처리되며 공식 경기 결과로 자동 정산됩니다. 위 목록에서 종료 경기를 클릭해 사전 점수와 최종 결과를 직접 확인할 수 있습니다.",
        "Cada registro no arquivo encerrado é travado antes do início e liquidado pelo placar oficial. Abra qualquer jogo encerrado acima para conferir a nota pré-jogo e o resultado.");
    put("hub.faq.q3",
        "How do daily free picks and the $1.99 72-Hour Pass work?",
        "每日免费场与 ¥14.4 看球口令卡如何体验？会员费用是多少？",
        "¿Cómo funcionan los 2 partidos gratis y el Pase de 72H de €1.83?",
        "毎日の無料試合と登録不要72時間パス(¥302)の使い方は？",
        "매일 무료 경기와 ₩2,786 72시간 패스는 어떻게 이용하나요?",
        "Como funcionam os 2 jogos grátis e o Passe 72H de R$11.54?");
    put("hub.faq.a3",
        "Tap 'Interactive App' to view 2 daily free high-confidence picks right away. For full access to all fixtures, get a $1.99 72-Hour Pass without registration or upgrade to $9.9/month, $19.9/quarter, or $39.9/year via Apple Pay / Google Pay or USDT / USDC.",
        "点击本页「进入 H5 应用」即可免费查看每日 2 场公开免费场；解锁全站全部赛事可免注册获取 ¥14.4 72 小时观赛通行码，或开通月卡 ¥72、季卡 ¥144、年卡 ¥289，支持 Apple Pay / Google Pay 及多链 USDT / USDC 结算。",
        "Pulse 'App Interactiva' para ver 2 partidos gratis al día. Para acceso total sin registro, adquiera el Pase 72H (€1.83) o membresía de €9.11/mes, €18/trimestre o €37/año.",
        "「Webアプリを開く」から毎日2試合の無料予想をすぐ確認できます。全試合の閲覧は登録不要の72時間パス（¥302）または月額¥1,505・四半期¥3,025・年額¥6,065の会員プランをご利用ください。",
        "'웹 앱 열기'를 누르면 매일 2경기의 무료 분석을 바로 볼 수 있습니다. 전체 경기 열람은 비회원 72시간 패스(₩2,786) 또는 월 ₩13,860 / 분기 ₩27,860 / 연 ₩55,860 플랜을 이용하세요.",
        "Clique em 'App Interativo' para ver 2 jogos grátis por dia. Para liberar tudo sem cadastro, adquira o Passe 72H (R$11.54) ou planos de R$57/mês, R$115/trimestre ou R$231/ano.");

    // Methodology page
    put("method.title",
        "Quantitative Methodology & Track Record Audit | Tianwen Sports",
        "实盘战绩统计口径与双引擎量化方法说明 | 天问体育",
        "Metodología Cuantitativa y Auditoría de Historial | Tianwen Sports",
        "定量分析手法・検証実績の集計基準 | Tianwen Sports",
        "정량 분석 방법론 및 실전 기록 감사 기준 | Tianwen Sports",
        "Metodologia Quantitativa e Auditoria de Histórico | Tianwen Sports");
    put("method.desc",
        "How Tianwen Sports calculates 0-100 AI confidence scores, locks pre-match timestamps (minute <= 0), converts Hong Kong odds, and audits 30-day win/push/loss records.",
        "公开说明天问体育 0-100 AI 指数计算框架、赛前时间戳锁定（recommend_minute <= 0）、亚盘/港盘赔率换算规则及近 30 日实盘全赢/半赢/走水/未中审计口径。",
        "Cómo Tianwen Sports calcula los índices de confianza IA (0-100), bloquea marcas de tiempo previas al partido (minute <= 0), convierte cuotas de Hong Kong y audita el historial de 30 días.",
        "Tianwen Sports の 0-100 AI信頼度スコア算出、試合前タイムスタンプ固定（minute <= 0）、香港オッズ換算、30日間実績監査の基準を公開します。",
        "Tianwen Sports의 0-100 AI 신뢰도 지수 산출, 경기 전 타임스탬프 잠금(minute <= 0), 홍콩 배당 환산 및 30일 적중 감사 기준을 공개합니다.",
        "Como a Tianwen Sports calcula pontuações de confiança IA (0-100), trava carimbos pré-jogo (minute <= 0), converte odds de Hong Kong e audita o histórico de 30 dias.");
    put("method.crumb",
        "Methodology & Audit",
        "实盘统计方法",
        "Metodología y Auditoría",
        "統計手法と監査",
        "방법론 및 감사",
        "Metodologia e Auditoria");
    put("method.badge",
        "Open Quantitative Audit Specification",
        "公开量化审计与统计口径规范",
        "Especificación Abierta de Auditoría Cuantitativa",
        "公開定量監査・集計仕様",
        "공개 정량 감사 및 통계 규격",
        "Especificação Aberta de Auditoria Quantitativa");
    put("method.h1",
        "Track Record Audit & Quantitative Methodology",
        "天问体育 AI 量化模型与实盘战绩统计方法说明",
        "Auditoría de Historial y Metodología Cuantitativa",
        "検証実績監査とAI定量分析手法",
        "실전 기록 감사 및 AI 정량 분석 방법론",
        "Auditoria de Histórico e Metodologia Quantitativa");
    put("method.ctaStats",
        "Open Live 30-Day Stats in App",
        "进入 H5 查看近30日实时战绩榜",
        "Ver Estadísticas 30D en la App",
        "アプリで30日間リアルタイム実績を見る",
        "앱에서 실시간 30일 기록 보기",
        "Ver Estatísticas 30D no App");
    put("method.ctaLedger",
        "Browse Verified Match Ledger",
        "查看公开完场复盘账本",
        "Ver Registro de Partidos Verificados",
        "公開検証済み試合台帳を見る",
        "공개 검증 경기 원장 보기",
        "Explorar Registro de Jogos Verificados");
    put("method.snapTitle",
        "Live 30-Day Audit Snapshot (90+ AI Score)",
        "当前 30 日高分实盘审计快照（AI ≥ 90）",
        "Instantánea de Auditoría 30D en Vivo (IA ≥ 90)",
        "現在の30日間高スコア監査スナップショット（AI ≥ 90）",
        "실시간 30일 고득점 감사 스냅샷 (AI ≥ 90)",
        "Resumo de Auditoria 30D ao Vivo (IA ≥ 90)");
    put("method.kpiLock",
        "Pre-Match Timestamp Lock",
        "赛前入库锁定门禁",
        "Bloqueo Temporal Pre-Partido",
        "試合前タイムスタンプ固定",
        "경기 전 타임스탬프 잠금",
        "Trava Temporal Pré-Jogo");
    put("method.kpiOdds",
        "Decimal Odds Standardization",
        "港盘转欧赔标准公式",
        "Estandarización de Cuotas Decimales",
        "デシマルオッズ標準換算式",
        "소수 배당 표준 환산식",
        "Padronização de Odds Decimais");
    put("method.s1.h2",
        "1. Dual-Model Confidence & Odds Comparison",
        "一、双模型评分与赔率隐含概率对比",
        "1. Confianza de Doble Modelo y Comparación de Cuotas",
        "1. デュアルモデル指数とオッズ暗黙確率の比較",
        "1. 듀얼 모델 신뢰 지수 및 배당 내재 확률 비교",
        "1. Confiança de Motor Duplo e Comparação de Odds");
    put("method.s1.p",
        "Tianwen aggregates pre-match confidence ratings from the Jiebao and Nami models, converts bookmaker odds into decimal format and market-implied probabilities, and publishes raw 30-day settled hit rates computed directly as SUM(hit) / SUM(settled).",
        "天问体育汇总「捷报」与「纳米」双模型赛前推荐评分，将机构盘口统一折算为十进制赔率与市场隐含概率，并按近 30 日已完场赛果直接统计原始命中率（SUM(hit) / SUM(settled)）。",
        "Tianwen reúne las puntuaciones de confianza pre-partido de los modelos Jiebao y Nami, convierte las cuotas a formato decimal y probabilidad implícita de mercado, y publica tasas de acierto reales de 30 días calculadas directamente como SUM(hit) / SUM(settled).",
        "TianwenはJiebaoとNamiの2モデルの試合前信頼スコアを集計し、ブックメーカーのオッズをデシマル形式と市場暗黙確率に換算したうえで、直近30日の確定勝率をSUM(hit) / SUM(settled)でそのまま公開します。",
        "Tianwen은 Jiebao와 Nami 두 모델의 경기 전 신뢰 점수를 집계하고 북메이커 배당을 소수 배당과 시장 내재 확률로 환산하며, 최근 30일 정산 적중률을 SUM(hit) / SUM(settled)로 직접 산출해 공개합니다.",
        "O Tianwen reúne as pontuações de confiança pré-jogo dos modelos Jiebao e Nami, converte as odds em formato decimal e probabilidade implícita de mercado e publica a taxa real de acerto em 30 dias calculada diretamente como SUM(hit) / SUM(settled).");
    put("method.s2.h2",
        "2. Pre-Match Lock & Anti-Retroactive Integrity",
        "二、赛前锁定与防事后篡改机制",
        "2. Bloqueo Pre-Partido e Integridad Anti-Alteración",
        "2. 試合前ロックと事後改ざん防止の仕組み",
        "2. 경기 전 잠금 및 사후 변조 방지 체계",
        "2. Trava Pré-Jogo e Integridade Anti-Alteração");
    put("method.s2.p",
        "Every public pre-match track record audit strictly filters is_latest = 1, primary recommendation role, and recommend_minute <= 0. Once a fixture kicks off, the locked pick direction, handicap line, and reference odds cannot be edited or deleted, and settlement outcomes (Full Win, Half Win, Push, Half Loss, Full Loss) are written automatically from official final scores.",
        "公开战绩审计严格限定主推版本（is_latest = 1 且 recommend_minute <= 0）。比赛开球后，赛前锁定的推荐方向、盘口与参考水位均不可事后改写或删除；终场哨响后由结算任务按官方完场比分自动写入全赢、半赢、走水、半输、全输状态并开放复盘。",
        "Toda auditoría pública filtra estrictamente is_latest = 1, rol principal y recommend_minute <= 0. Tras el inicio del partido, la dirección, el hándicap y la cuota de referencia no pueden editarse ni eliminarse; los resultados se liquidan automáticamente según el marcador oficial.",
        "公開実績監査では is_latest = 1、主推シグナル、recommend_minute <= 0 を厳格に抽出します。キックオフ後は推奨方向・ハンディキャップ・参考オッズの変更・削除は一切不可となり、公式終了スコアに基づき自動確定されます。",
        "공개 기록 감사는 is_latest = 1, 메인 픽, recommend_minute <= 0 조건만 엄격히 집계합니다. 킥오프 이후에는 잠긴 추천 방향·핸디캡·기준 배당을 수정하거나 삭제할 수 없으며, 공식 최종 스코어로 자동 정산됩니다.",
        "Toda auditoria pública filtra estritamente is_latest = 1, seleção principal e recommend_minute <= 0. Após o início da partida, direção, handicap e odds de referência não podem ser editados ou removidos, sendo liquidados automaticamente pelo placar oficial.");
    put("method.s3.h2",
        "3. Handicap Sign & Settlement Definitions",
        "三、盘口视角与结算口径说明",
        "3. Signo del Hándicap y Reglas de Liquidación",
        "3. ハンディキャップ表記と確定ルール",
        "3. 핸디캡 기준 및 정산 정의",
        "3. Sinal de Handicap e Regras de Liquidação");
    put("method.s3.p",
        "All Asian Handicap lines are stored from the Home team perspective (+0.5 means Home +0.5; -0.5 means Home -0.5). 1X2 markets use decimal odds directly, while Asian Handicap and Over/Under Hong Kong odds convert to decimal via 1.0 + odds. Void or postponed matches (status 9) are excluded from win-rate denominators.",
        "所有亚盘盘口均以主队视角存储（如 -0.5 代表主让半球，+0.5 代表主受让半球）。欧赔直接采用十进制小数赔率，亚盘与大小球香港盘通过 1.0 + odds 换算为标准十进制赔率。推迟或作废赛事（状态码 9）不计入胜率分母。",
        "Todas las líneas de Hándicap Asiático se guardan desde la perspectiva local (+0.5 = Local +0.5; -0.5 = Local -0.5). El mercado 1X2 usa cuotas decimales directas; Hándicap Asiático y Más/Menos en formato Hong Kong se convierten mediante 1.0 + odds. Los partidos anulados o pospuestos (estado 9) se excluyen del denominador.",
        "アジアンハンディキャップはすべてホームチーム基準で記録されます（+0.5はホーム+0.5、-0.5はホーム-0.5）。1X2はデシマルオッズをそのまま使用し、香港オッズは 1.0 + odds で換算します。中止・延期試合（ステータス9）は的中率の分母から除外されます。",
        "모든 아시안 핸디캡 라인은 홈팀 기준으로 저장됩니다(+0.5는 홈 +0.5, -0.5는 홈 -0.5). 1X2는 소수 배당을 그대로 사용하며 홍콩 배당은 1.0 + odds로 환산합니다. 취소·연기 경기(상태 9)는 적중률 분모에서 제외됩니다.",
        "Todas as linhas de Handicap Asiático são armazenadas na perspectiva do mandante (+0.5 = Casa +0.5; -0.5 = Casa -0.5). O mercado 1X2 usa odds decimais diretamente; odds de Hong Kong são convertidas via 1.0 + odds. Jogos adiados ou anulados (status 9) ficam fora do denominador.");

    // Match detail page
    put("match.notFound.title",
        "Match Report Not Found | Tianwen Sports",
        "未找到该场赛事分析 | 天问体育",
        "Informe de Partido No Encontrado | Tianwen Sports",
        "試合レポートが見つかりません | Tianwen Sports",
        "경기 리포트를 찾을 수 없습니다 | Tianwen Sports",
        "Relatório de Jogo Não Encontrado | Tianwen Sports");
    put("match.notFound.h2",
        "Fixture Report Not Found",
        "未找到该场赛事记录",
        "Informe de Partido No Encontrado",
        "該当する試合レコードがありません",
        "해당 경기 기록을 찾을 수 없습니다",
        "Registro da Partida Não Encontrado");
    put("match.notFound.p",
        "This fixture ID may have expired or been superseded.",
        "该场次编号可能已过期或合并更新。",
        "Es posible que este identificador haya expirado o sido reemplazado.",
        "この試合IDは期限切れまたは更新により統合された可能性があります。",
        "해당 경기 ID가 만료되었거나 업데이트로 대체되었을 수 있습니다.",
        "Este ID de partida pode ter expirado ou sido substituído.");
    put("match.notFound.cta",
        "Back to All Predictions",
        "返回赛事预测汇总",
        "Volver a Todas las Predicciones",
        "全試合予測へ戻る",
        "전체 경기 예측으로 돌아가기",
        "Voltar para Todas as Previsões");
    put("match.home", "Home", "主队", "Local", "ホーム", "홈", "Casa");
    put("match.away", "Away", "客队", "Visitante", "アウェイ", "원정", "Fora");
    put("match.signalH2",
        "Quantitative Model Signal & Verification",
        "AI 模型结论与实盘核验",
        "Señal del Modelo Cuantitativo y Verificación",
        "AI 定量モデル結論と結果検証",
        "AI 정량 모델 시그널 및 검증",
        "Sinal do Modelo Quantitativo e Verificação");
    put("match.lockH3",
        "Pre-Match Pick Direction & Score Projection Protected",
        "本场赛前高分方向与泊松参考比分保护中",
        "Dirección Pre-Partido y Marcador Proyectado Protegidos",
        "試合前の推奨方向およびポアソン予想スコアは保護中です",
        "경기 전 추천 방향 및 푸아송 예상 스코어 보호 중",
        "Direção Pré-Jogo e Placar Projetado Protegidos");
    put("match.lockP",
        "To protect active subscriber value before kickoff, full handicap direction, odds, Kelly edge, and Poisson score projections are unlocked inside the interactive Tianwen Web App. Once settled, full verification is published openly on this page.",
        "为保障会员与单场解锁权益，开赛前的具体推荐方向、盘口赔率、凯利指数与泊松参考比分请在天问 H5 主应用内查看（新用户注册即赠免费查看次数）；比赛完场结算后本页将自动免费公开完整复盘。",
        "Para proteger el valor de los suscriptores antes del inicio, la dirección completa, cuotas, ventaja Kelly y proyección Poisson se desbloquean en la App Web interactiva. Una vez finalizado el partido, la verificación completa se publica abiertamente aquí.",
        "キックオフ前の会員価値を保護するため、推奨方向・オッズ・ケリー指標・ポアソン予想スコアは Tianwen Web アプリ内でロック解除できます。試合確定後、完全な検証結果がこのページで無料公開されます。",
        "킥오프 전 구독자 가치를 보호하기 위해 전체 핸디캡 방향, 배당, 켈리 지수 및 푸아송 예상 스코어는 Tianwen 웹 앱 내에서 잠금 해제할 수 있습니다. 경기 정산 후에는 이 페이지에 전체 검증 결과가 무료 공개됩니다.",
        "Para proteger o valor dos assinantes antes do início, a direção completa, odds, vantagem Kelly e projeção de Poisson são desbloqueadas no App Web interativo. Após o encerramento, a verificação completa é publicada abertamente nesta página.");
    put("match.unlockCta",
        "Unlock Full Analysis in Web App",
        "进入天问 H5 解锁本场预测",
        "Desbloquear Análisis Completo en la App",
        "Webアプリで詳細分析を解除",
        "웹 앱에서 전체 분석 잠금 해제",
        "Desbloquear Análise Completa no App");
    put("match.sig.engine", "Model Engine", "分析模型", "Motor del Modelo", "分析モデル", "분석 모델", "Motor do Modelo");
    put("match.sig.market", "Market Type", "玩法类型", "Tipo de Mercado", "市場タイプ", "마켓 유형", "Tipo de Mercado");
    put("match.sig.pick", "AI Pick Direction", "AI 推荐方向", "Dirección IA", "AI 推奨方向", "AI 추천 방향", "Direção IA");
    put("match.sig.odds", "Reference Odds", "参考水位", "Cuota de Referencia", "参考オッズ", "기준 배당", "Odd de Referência");
    put("match.sig.conf", "AI Confidence", "AI 置信度指数", "Confianza IA", "AI 信頼度指数", "AI 신뢰도 지수", "Confiança IA");
    put("match.sig.status", "Settlement Status", "实盘结算状态", "Estado de Liquidación", "確定ステータス", "정산 상태", "Status de Liquidação");
    put("match.aiBreakdown",
        "AI Quantitative Match Breakdown",
        "AI 深度基本面与盘路推演复盘",
        "Desglose Cuantitativo de IA",
        "AI 定量ファンダメンタル・市場分析",
        "AI 정량 경기 심층 분석",
        "Análise Quantitativa Detalhada de IA");
    put("match.dualModel", "Dual-Model Consensus: ", "双模型共振研判：", "Consenso Dual: ", "デュアルモデル合意：", "듀얼 모델 합의: ", "Consenso Dual: ");
    put("match.lineFlow", "Market Line Dynamics: ", "盘赔资金轨迹：", "Dinámica de Cuotas: ", "オッズ推移：", "배당 흐름: ", "Dinâmica de Mercado: ");
    put("match.postReview", "Post-Match Verification: ", "赛后实盘复盘：", "Verificación Post-Partido: ", "試合後検証：", "경기 후 검증: ", "Verificação Pós-Jogo: ");
    put("match.teaser", "Pre-Match Tactical Preview", "赛前量化前瞻速览", "Vista Previa Táctica", "試合前プレビュー", "경기 전 정량 프리뷰", "Prévia Tática Pré-Jogo");
    put("match.poissonH3",
        "Poisson Pre-Match Probability Distribution",
        "泊松分布赛前胜平负概率推演",
        "Distribución de Probabilidad Poisson",
        "ポアソン分布 試合前勝敗確率モデル",
        "푸아송 분포 경기 전 승무패 확률",
        "Distribuição de Probabilidade Poisson");
    put("match.pHome", "Home Win Prob", "主胜概率", "Prob. Local", "ホーム勝利確率", "홈 승 확률", "Prob. Casa");
    put("match.pDraw", "Draw Prob", "平局概率", "Prob. Empate", "引き分け確率", "무승부 확률", "Prob. Empate");
    put("match.pAway", "Away Win Prob", "客胜概率", "Prob. Visitante", "アウェイ勝利確率", "원정 승 확률", "Prob. Fora");
    put("match.projScore", "Projected Score", "泊松参考比分", "Marcador Proyectado", "予想スコア", "예상 스코어", "Placar Projetado");
    put("match.timelineH3",
        "Same-Match Signal Timeline",
        "同场历史信号演进轨迹",
        "Línea Temporal de Señales",
        "同試合シグナル推移タイムライン",
        "동일 경기 시그널 타임라인",
        "Linha do Tempo de Sinais");
    put("match.tl.time", "Timestamp", "生成时间", "Hora", "時刻", "시간", "Horário");
    put("match.tl.stage", "Stage", "阶段", "Fase", "フェーズ", "단계", "Fase");
    put("match.tl.model", "Model", "模型", "Modelo", "モデル", "모델", "Modelo");
    put("match.tl.status", "Status", "状态", "Estado", "状態", "상태", "Status");
    put("match.openInApp",
        "Open Match in Interactive H5 App",
        "在交互式 H5 中打开本场详情",
        "Abrir Partido en la App Interactiva",
        "Webアプリで試合詳細を開く",
        "웹 앱에서 경기 상세 열기",
        "Abrir Partida no App Interativo");
    put("match.browseMore",
        "Browse More Fixtures",
        "查看更多赛事预测",
        "Ver Más Partidos",
        "他の試合予測を見る",
        "더 많은 경기 보기",
        "Ver Mais Jogos");

    // Footer & Chat
    put("footer.disclaimer",
        "Disclaimer: For statistical & informational purposes only. No guaranteed outcomes. Tianwen Sports AI provides quantitative match modeling and historical performance auditing without wagering services.",
        "免责声明：本平台全部数据与模型评分仅作为客观体育统计与量化信息参考（For statistical & informational purposes only. No guaranteed outcomes.），不提供任何代投与博彩服务。",
        "Aviso legal: Solo con fines estadísticos e informativos. Sin resultados garantizados. Tianwen Sports AI ofrece modelado cuantitativo y auditoría histórica sin servicios de apuestas.",
        "免責事項：統計および情報提供のみを目的としており、結果を保証するものではありません。Tianwen Sports AIは賭博サービスを提供せず、定量モデルと実績監査のみを提供します。",
        "면책 조항: 본 플랫폼의 모든 데이터와 모델 점수는 통계 및 정보 참고용이며 결과를 보장하지 않습니다. Tianwen Sports AI는 베팅 서비스를 제공하지 않습니다.",
        "Aviso legal: Apenas para fins estatísticos e informativos. Sem garantia de resultados. A Tianwen Sports AI oferece modelagem quantitativa e auditoria histórica sem serviços de apostas.");
    put("footer.contact",
        "Contact & B2B",
        "商务合作",
        "Contacto y B2B",
        "お問い合わせ・B2B",
        "문의 및 B2B",
        "Contato e B2B");
    put("chat.title",
        "Tianwen & KitSpry Support",
        "天问体育 & 商务合作客服",
        "Soporte Tianwen y KitSpry",
        "Tianwen・KitSpry サポート",
        "Tianwen & KitSpry 고객지원",
        "Suporte Tianwen e KitSpry");
    put("chat.subtitle",
        "AI instant reply · Direct human handoff",
        "AI 实时解答 · 支持转接人工顾问",
        "Respuesta IA instantánea · Asesor humano",
        "AI即時回答・専任スタッフへ接続",
        "AI 즉시 답변 · 전문 상담원 연결",
        "Resposta instantânea IA · Consultor humano");

    // Status labels
    put("status.1", "Won", "命中", "Acertado", "的中", "적중", "Acerto");
    put("status.4", "Half Win", "半赢", "Medio Acierto", "半的中", "반적중", "Meio Acerto");
    put("status.3", "Push", "走水", "Empate / Nulo", "引き分け", "무효(적특)", "Empate");
    put("status.2", "Loss", "未中", "Fallado", "不的中", "미적중", "Erro");
    put("status.5", "Half Loss", "半输", "Media Pérdida", "半不的中", "반미적중", "Meia Perda");
    put("status.9", "Void", "作废", "Anulado", "無効", "취소", "Anulado");
    put("status.0", "Upcoming", "待开赛", "Próximo", "開催前", "예정", "Em breve");
  }

  private TianwenSeoI18n() {}

  private static void put(
      String key, String en, String zh, String es, String ja, String ko, String pt) {
    Map<String, String> row = new LinkedHashMap<>();
    row.put("en", en);
    row.put("zh", zh);
    row.put("es", es);
    row.put("ja", ja);
    row.put("ko", ko);
    row.put("pt", pt);
    DICT.put(key, row);
  }

  private static void putLeague(
      String slug, String en, String zh, String es, String ja, String ko, String pt) {
    Map<String, String> row = new LinkedHashMap<>();
    row.put("en", en);
    row.put("zh", zh);
    row.put("es", es);
    row.put("ja", ja);
    row.put("ko", ko);
    row.put("pt", pt);
    LEAGUE_NAMES.put(slug, row);
  }

  /**
   * 规范化外部传入语种代码，仅允许 6 种受支持语种，未知值默认回退英文。
   *
   * @param raw 原始语种字符串
   * @return 规范化后的语种代码（en / zh / es / ja / ko / pt）
   */
  public static String normalize(String raw) {
    if (raw == null || raw.isBlank()) return "en";
    String clean = raw.trim().toLowerCase(Locale.ROOT);
    if (clean.startsWith("zh")) return "zh";
    if (clean.startsWith("es")) return "es";
    if (clean.startsWith("ja")) return "ja";
    if (clean.startsWith("ko")) return "ko";
    if (clean.startsWith("pt")) return "pt";
    return "en";
  }

  /**
   * 判断规范化后的语种是否为中文。
   *
   * @param lang 语种代码
   * @return 中文返回 true，其余 5 语种返回 false
   */
  public static boolean isZh(String lang) {
    return "zh".equals(normalize(lang));
  }

  /**
   * 获取指定语种的完整规格对象。
   *
   * @param lang 语种代码
   * @return 语种规格对象
   */
  public static LangSpec spec(String lang) {
    return SPEC_MAP.getOrDefault(normalize(lang), ALL_SPECS.get(0));
  }

  /**
   * 返回按固定顺序排列的 6 语种规格列表（en / zh / es / ja / ko / pt）。
   *
   * @return 不可变语种规格列表
   */
  public static List<LangSpec> allSpecs() {
    return ALL_SPECS;
  }

  /**
   * 将英文根相对路径转换为指定语种对应的公开 SEO 相对路径。
   *
   * @param lang 目标语种代码
   * @param enPath 英文根相对路径（必须以 {@code /} 开头）
   * @return 带语种前缀的相对路径（英文保持原路径）
   */
  public static String localizePath(String lang, String enPath) {
    String prefix = spec(lang).pathPrefix();
    if (prefix.isEmpty()) return enPath;
    return prefix + enPath;
  }

  /**
   * 获取主站 KitSpry 品牌链接前缀（中文指向 /zh/，其余指向根路径 /）。
   *
   * @param lang 语种代码
   * @return KitSpry 品牌子路径前缀
   */
  public static String brandPathPrefix(String lang) {
    return isZh(lang) ? "/zh/" : "/";
  }

  /**
   * 按键获取指定语种的译文，缺失时回退英文。
   *
   * @param lang 语种代码
   * @param key 文案键名
   * @return 对应语种文案
   */
  public static String tx(String lang, String key) {
    Map<String, String> row = DICT.get(key);
    if (row == null) return "";
    String n = normalize(lang);
    String val = row.get(n);
    if (val != null && !val.isEmpty()) return val;
    return row.getOrDefault("en", "");
  }

  /**
   * 翻译比赛结算状态码为当前语种标签。
   *
   * @param status 状态码字符串（0/1/2/3/4/5/9）
   * @param lang 语种代码
   * @return 本地化状态标签
   */
  public static String translateStatus(String status, String lang) {
    String key = "status." + (status == null ? "0" : status.trim());
    if (!DICT.containsKey(key)) key = "status.0";
    return tx(lang, key);
  }

  /**
   * 获取常青核心联赛在指定语种下的展示名称。
   *
   * @param lang 语种代码
   * @param hub 联赛规格对象
   * @return 本地化联赛名称
   */
  public static String leagueName(String lang, LeagueHubSpec hub) {
    if (hub == null) return "";
    String n = normalize(lang);
    Map<String, String> row = LEAGUE_NAMES.get(hub.slug());
    if (row != null && row.containsKey(n)) return row.get(n);
    return isZh(n) ? hub.zhName() : hub.enName();
  }

  /**
   * 生成常青核心联赛专题页的本地化 SEO 标题。
   *
   * @param lang 语种代码
   * @param hub 联赛规格对象
   * @return 本地化页面标题
   */
  public static String leagueTitle(String lang, LeagueHubSpec hub) {
    String n = normalize(lang);
    if ("en".equals(n)) return hub.enTitle();
    if ("zh".equals(n)) return hub.zhTitle();
    String name = leagueName(n, hub);
    switch (n) {
      case "es":
        return name + " Predicciones IA y Probabilidades Cuantitativas | Tianwen Sports";
      case "ja":
        return name + " AI試合予測・定量確率分析と検証実績 | Tianwen Sports";
      case "ko":
        return name + " AI 경기 예측 및 정량 확률 분석 | Tianwen Sports";
      case "pt":
        return name + " Previsões de IA e Probabilidades Quantitativas | Tianwen Sports";
      default:
        return hub.enTitle();
    }
  }

  /**
   * 生成常青核心联赛专题页的本地化 Meta 描述。
   *
   * @param lang 语种代码
   * @param hub 联赛规格对象
   * @return 本地化页面描述
   */
  public static String leagueDesc(String lang, LeagueHubSpec hub) {
    String n = normalize(lang);
    if ("en".equals(n)) return hub.enDesc();
    if ("zh".equals(n)) return hub.zhDesc();
    String name = leagueName(n, hub);
    switch (n) {
      case "es":
        return "Proyecciones diarias de "
            + name
            + " con modelos duales de IA (Jiebao y Nami), índices de confianza 0-100 y resultados liquidados verificados.";
      case "ja":
        return name
            + "の最新試合をデュアルAIモデル（Jiebao・Nami）で定量分析。0-100信頼度スコアと終了試合の公開検証レポートを提供。";
      case "ko":
        return name
            + " 경기의 듀얼 AI 모델(Jiebao·Nami) 정량 분석, 0-100 신뢰도 지수 및 종료 경기 공개 검증 리포트를 제공합니다.";
      case "pt":
        return "Projeções diárias de "
            + name
            + " com modelos duplos de IA (Jiebao e Nami), índices de confiança 0-100 e resultados liquidados verificados.";
      default:
        return hub.enDesc();
    }
  }

  /**
   * 生成常青核心联赛专题页的本地化 H1 主标题。
   *
   * @param lang 语种代码
   * @param hub 联赛规格对象
   * @return 本地化 H1 标题
   */
  public static String leagueH1(String lang, LeagueHubSpec hub) {
    String n = normalize(lang);
    String name = leagueName(n, hub);
    switch (n) {
      case "zh":
        return name + "赛事 AI 量化预测与实盘复盘";
      case "es":
        return "Predicciones IA y Probabilidades de " + name;
      case "ja":
        return name + " AI 定量予測・勝敗確率分析";
      case "ko":
        return name + " AI 정량 예측 및 경기 확률 분석";
      case "pt":
        return "Previsões IA e Probabilidades — " + name;
      default:
        return name + " AI Predictions & Match Probabilities";
    }
  }

  /**
   * 生成常青联赛 FAQ 问答标题。
   *
   * @param lang 语种代码
   * @param hub 联赛规格对象
   * @return 本地化 FAQ 问题
   */
  public static String leagueFaqQ(String lang, LeagueHubSpec hub) {
    String n = normalize(lang);
    String name = leagueName(n, hub);
    switch (n) {
      case "zh":
        return name + " AI 量化评分是如何生成的？";
      case "es":
        return "¿Cómo se generan las predicciones IA de " + name + "?";
      case "ja":
        return name + " のAI定量スコアはどのように算出されますか？";
      case "ko":
        return name + " AI 정량 신뢰도 점수는 어떻게 산출되나요?";
      case "pt":
        return "Como são geradas as previsões de IA para " + name + "?";
      default:
        return "How are " + name + " AI predictions generated?";
    }
  }

  /**
   * 生成常青联赛 FAQ 问答正文。
   *
   * @param lang 语种代码
   * @return 本地化 FAQ 回答
   */
  public static String leagueFaqA(String lang) {
    switch (normalize(lang)) {
      case "zh":
        return "每场赛前综合捷报泊松基本面推演与纳米高频盘赔动量，生成 0-100 分量化置信度评级并在开赛前锁定时间戳。";
      case "es":
        return "Cada partido combina el modelado fundamental Poisson de Jiebao y la velocidad de cuotas de Nami en un índice de confianza de 0 a 100 antes del inicio.";
      case "ja":
        return "各試合はJiebaoのポアソン基本分析とNamiのオッズ変動速度を統合し、キックオフ前に0-100の信頼度スコアとしてタイムスタンプ固定されます。";
      case "ko":
        return "각 경기는 킥오프 전 Jiebao 푸아송 펀더멘털 모델과 Nami 배당 변동 속도를 결합하여 0-100 신뢰도 지수로 타임스탬프 잠금됩니다.";
      case "pt":
        return "Cada partida combina a modelagem fundamental Poisson do Jiebao e a velocidade das linhas do Nami em um índice de confiança de 0 a 100 antes do início.";
      default:
        return "Each fixture combines Jiebao fundamental Poisson modeling and Nami market-line velocity into a 0-100 confidence rating prior to kickoff.";
    }
  }

  /**
   * 生成单场赛事详情页的本地化 SEO 标题。
   *
   * @param lang 语种代码
   * @param home 主队名称
   * @param away 客队名称
   * @param league 联赛名称
   * @return 本地化页面标题
   */
  public static String matchTitle(String lang, String home, String away, String league) {
    switch (normalize(lang)) {
      case "zh":
        return home + " vs " + away + " · " + league + " AI赛前量化分析与复盘 | 天问体育";
      case "es":
        return home + " vs " + away + " — " + league + " Análisis IA y Proyección | Tianwen Sports";
      case "ja":
        return home + " 対 " + away + " 試合・選手データ分析とAI勝敗予想【" + league + "】";
      case "ko":
        return home + " vs " + away + " — " + league + " AI 경기 분석 및 예측 | Tianwen Sports";
      case "pt":
        return home + " vs " + away + " — " + league + " Análise IA e Projeção | Tianwen Sports";
      default:
        return home + " vs " + away + " — " + league + " AI Match Analysis & Projection | Tianwen Sports";
    }
  }

  /**
   * 生成单场赛事详情页的本地化 Meta 描述。
   *
   * @param lang 语种代码
   * @param home 主队名称
   * @param away 客队名称
   * @param league 联赛名称
   * @param matchTime 开赛时间
   * @param rate AI 指数
   * @param modelName 模型名称
   * @return 本地化页面描述
   */
  public static String matchDesc(
      String lang,
      String home,
      String away,
      String league,
      String matchTime,
      String rate,
      String modelName) {
    switch (normalize(lang)) {
      case "zh":
        return league
            + " "
            + home
            + " 对阵 "
            + away
            + "（"
            + matchTime
            + "），"
            + modelName
            + " AI 置信度评分 "
            + rate
            + " 分，查看泊松比分推演、盘口演进与完场实盘核验。";
      case "es":
        return league
            + ": "
            + home
            + " vs "
            + away
            + " ("
            + matchTime
            + "). Índice de confianza IA "
            + rate
            + "/100 por "
            + modelName
            + ". Probabilidades Poisson, evolución de cuotas y resultado verificado.";
      case "ja":
        return league
            + " "
            + home
            + " 対 "
            + away
            + "（"
            + matchTime
            + "）："
            + modelName
            + " AI信頼度スコア "
            + rate
            + "/100。試合スタッツ・選手データ傾向、オッズ確率推移、7日間無料AI勝敗予想と確定検証結果を確認。";
      case "ko":
        return league
            + " "
            + home
            + " vs "
            + away
            + " ("
            + matchTime
            + "): "
            + modelName
            + " AI 신뢰도 지수 "
            + rate
            + "/100. 푸아송 확률, 배당 흐름 및 검증 결과 확인.";
      case "pt":
        return league
            + ": "
            + home
            + " vs "
            + away
            + " ("
            + matchTime
            + "). Índice de confiança IA "
            + rate
            + "/100 por "
            + modelName
            + ". Probabilidades Poisson, histórico de linhas e resultado verificado.";
      default:
        return league
            + " fixture "
            + home
            + " vs "
            + away
            + " ("
            + matchTime
            + "): AI confidence score "
            + rate
            + "/100 by "
            + modelName
            + ". View Poisson probabilities, line history, and verified outcome.";
    }
  }

  /**
   * 生成单场赛事详情页的本地化引导摘要文案。
   *
   * @param lang 语种代码
   * @param modelName 模型名称
   * @param rate AI 指数
   * @return 本地化引导文案
   */
  public static String matchLead(String lang, String modelName, String rate) {
    switch (normalize(lang)) {
      case "zh":
        return "本场分析由「" + modelName + "」量化生成，综合 AI 置信度指数 " + rate + " 分。";
      case "es":
        return "Informe cuantitativo generado por "
            + modelName
            + " con una puntuación de confianza IA de "
            + rate
            + " / 100.";
      case "ja":
        return modelName + " により生成された定量レポート（総合AI信頼度指数 " + rate + " / 100）。";
      case "ko":
        return modelName + " 엔진이 생성한 정량 리포트 (종합 AI 신뢰도 지수 " + rate + " / 100).";
      case "pt":
        return "Relatório quantitativo gerado por "
            + modelName
            + " com pontuação de confiança IA de "
            + rate
            + " / 100.";
      default:
        return "Quantitative fixture report generated by "
            + modelName
            + " with an AI confidence rating of "
            + rate
            + " / 100.";
    }
  }

  /**
   * 向 HTML 头部追加 6 语种及 x-default 的 hreflang 互链标签。
   *
   * @param sb HTML 字符串构建器
   * @param origin 站点协议与域名
   * @param enPath 英文根相对路径
   */
  public static void appendHreflangLinks(StringBuilder sb, String origin, String enPath) {
    for (LangSpec s : ALL_SPECS) {
      String href = origin + localizePath(s.code(), enPath);
      sb.append("  <link rel=\"alternate\" hreflang=\"")
          .append(s.hreflang())
          .append("\" href=\"")
          .append(esc(href))
          .append("\">\n");
    }
    sb.append("  <link rel=\"alternate\" hreflang=\"x-default\" href=\"")
        .append(esc(origin + enPath))
        .append("\">\n");
  }

  /**
   * 返回目标语种在当前页面语言下的次级译名，用于语言下拉菜单双标注防误切。
   *
   * @param activeLang 当前激活的页面语种代码
   * @param targetLang 菜单项对应的目标语种代码
   * @return 次级译名；与母语相同时返回空串
   */
  private static String secondaryLangName(String activeLang, String targetLang) {
    if (activeLang != null && activeLang.equals(targetLang)) {
      return "";
    }
    return switch (activeLang == null ? "en" : activeLang) {
      case "zh" -> switch (targetLang) {
        case "en" -> "英语";
        case "es" -> "西班牙语";
        case "ja" -> "日语";
        case "ko" -> "韩语";
        case "pt" -> "葡萄牙语";
        default -> "";
      };
      case "es" -> switch (targetLang) {
        case "en" -> "Inglés";
        case "zh" -> "Chino";
        case "ja" -> "Japonés";
        case "ko" -> "Coreano";
        case "pt" -> "Portugués";
        default -> "";
      };
      case "ja" -> switch (targetLang) {
        case "en" -> "英語";
        case "zh" -> "中国語";
        case "es" -> "スペイン語";
        case "ko" -> "韓国語";
        case "pt" -> "ポルトガル語";
        default -> "";
      };
      case "ko" -> switch (targetLang) {
        case "en" -> "영어";
        case "zh" -> "중국어";
        case "es" -> "스페인어";
        case "ja" -> "일본어";
        case "pt" -> "포르투갈어";
        default -> "";
      };
      case "pt" -> switch (targetLang) {
        case "en" -> "Inglês";
        case "zh" -> "Chinês";
        case "es" -> "Espanhol";
        case "ja" -> "Japonês";
        case "ko" -> "Coreano";
        default -> "";
      };
      default -> switch (targetLang) {
        case "zh" -> "Chinese";
        case "es" -> "Spanish";
        case "ja" -> "Japanese";
        case "ko" -> "Korean";
        case "pt" -> "Portuguese";
        default -> "";
      };
    };
  }

  /**
   * 渲染顶部 6 国旗悬浮下拉语言切换器 HTML。
   *
   * @param sb HTML 字符串构建器
   * @param currentLang 当前页面语种代码
   * @param origin 站点协议与域名
   * @param enPath 当前页面对应的英文根相对路径
   */
  public static void appendLangSwitcher(
      StringBuilder sb, String currentLang, String origin, String enPath) {
    LangSpec cur = spec(currentLang);
    sb.append("      <details class=\"ks-lang-dd\" data-lang-dd>");
    sb.append("<summary class=\"ks-lang-trigger\" aria-label=\"")
        .append(esc(tx(cur.code(), "nav.switchLang")))
        .append("\">");
    sb.append(cur.flagSvg());
    sb.append("<span>").append(esc(cur.nativeName())).append("</span>");
    sb.append(
        "<svg class=\"ks-lang-chev\" viewBox=\"0 0 20 20\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\" aria-hidden=\"true\"><path d=\"M5.5 7.5 10 12l4.5-4.5\"/></svg>");
    sb.append("</summary>");
    sb.append("<div class=\"ks-lang-menu\" role=\"menu\">");
    for (LangSpec s : ALL_SPECS) {
      boolean active = s.code().equals(cur.code());
      String href = origin + localizePath(s.code(), enPath);
      sb.append("<a class=\"ks-lang-item")
          .append(active ? " is-active" : "")
          .append("\" role=\"menuitemradio\" aria-checked=\"")
          .append(active ? "true" : "false")
          .append("\" href=\"")
          .append(esc(href))
          .append("\">");
      String secLabel = secondaryLangName(cur.code(), s.code());
      sb.append("<span class=\"ks-lang-left\">")
          .append(s.flagSvg())
          .append("<span>")
          .append(esc(s.nativeName()))
          .append("</span>");
      if (!secLabel.isEmpty()) {
        sb.append("<span class=\"ks-lang-code\">")
            .append(esc(secLabel))
            .append("</span>");
      }
      sb.append("</span>");
      if (active) {
        sb.append(
            "<svg class=\"ks-lang-check\" viewBox=\"0 0 20 20\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2.2\" stroke-linecap=\"round\" stroke-linejoin=\"round\" aria-hidden=\"true\"><path d=\"M4.5 10.5 8.2 14.2 15.5 6.8\"/></svg>");
      }
      sb.append("</a>");
    }
    sb.append("</div></details>");
  }

  /**
   * 向 Sitemap XML 追加指定英文路径对应的全部 6 语种 URL 条目及 6 路 hreflang 互链。
   *
   * @param sb XML 字符串构建器
   * @param origin 站点协议与域名
   * @param enPath 英文根相对路径
   * @param lastMod 最后更新日期（yyyy-MM-dd）
   * @param freq 更新频率（hourly / daily / weekly）
   * @param priority 权重优先级
   */
  public static void appendSitemapMultilangUrls(
      StringBuilder sb,
      String origin,
      String enPath,
      String lastMod,
      String freq,
      String priority) {
    for (LangSpec current : ALL_SPECS) {
      String locHref = origin + localizePath(current.code(), enPath);
      sb.append("  <url>\n");
      sb.append("    <loc>").append(esc(locHref)).append("</loc>\n");
      sb.append("    <lastmod>").append(esc(lastMod)).append("</lastmod>\n");
      sb.append("    <changefreq>").append(freq).append("</changefreq>\n");
      sb.append("    <priority>").append(priority).append("</priority>\n");
      for (LangSpec alt : ALL_SPECS) {
        String altHref = origin + localizePath(alt.code(), enPath);
        sb.append("    <xhtml:link rel=\"alternate\" hreflang=\"")
            .append(alt.hreflang())
            .append("\" href=\"")
            .append(esc(altHref))
            .append("\"/>\n");
      }
      sb.append("    <xhtml:link rel=\"alternate\" hreflang=\"x-default\" href=\"")
          .append(esc(origin + enPath))
          .append("\"/>\n");
      sb.append("  </url>\n");
    }
  }

  private static String esc(String s) {
    if (s == null) return "";
    return s.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;");
  }
}
