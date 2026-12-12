package com.ruoyi.tianwen.service.impl;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.tianwen.domain.TianwenCommunityPost;
import com.ruoyi.tianwen.domain.TianwenH5User;
import com.ruoyi.tianwen.domain.TianwenPayOrder;
import com.ruoyi.tianwen.domain.TianwenWithdrawOrder;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 天问体育私密 Telegram 运营通知与每日总览摘要服务。
 *
 * <p>通过统一 Ops Bridge（{@code OPS_BRIDGE_URL} / {@code OPS_BRIDGE_SECRET}）或直连 Bot API
 * 异步投递留白卡片通知，内置有界冷却去重映射与严格 PII/地址脱敏，并向 Pulse 晚报提供只读日报查询。
 */
@Service
public class TianwenOpsAlertService {

    private static final Logger log = LoggerFactory.getLogger(TianwenOpsAlertService.class);
    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter BJ_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Pattern ISO_DAY_PATTERN = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    private static final int MAX_COOLDOWN_ENTRIES = 2000;
    private static final int MAX_ATTRIBUTION_CACHE = 2000;
    private static final String DEFAULT_PULSE_CONVERSION_URL = "https://kitspry.com/api/pulse/conversion";
    private static final java.util.Set<String> INTERNAL_SMOKE_DOMAINS = java.util.Set.of(
            "test.local", "qa.local", "smoke.local", "e2e.local", "probe.local",
            "dev.local", "mock.local", "fake.local", "demo.local", "localhost", "invalid");
    private static final List<String> INTERNAL_SMOKE_DOMAIN_SUFFIXES = List.of(".invalid", ".localhost", ".local");
    private static final java.util.Set<String> OWN_PROJECT_DOMAINS = java.util.Set.of(
            "kitspry.com", "spaceiax.com", "xai-hk.com", "czfxaw.com", "lookfunny.xyz", "maxlhc.com");
    private static final Pattern OWN_DOMAIN_TEST_PREFIX = Pattern.compile("^(?:qa|smoke|probe|e2e|autotest)[._+-]", Pattern.CASE_INSENSITIVE);
    private static final java.util.Set<String> EXTERNAL_TEST_DOMAINS = java.util.Set.of(
            "example.com", "example.org", "example.net", "example.edu",
            "test", "test.dev", "mailinator.com", "guerrillamail.com",
            "10minutemail.com", "yopmail.com", "tempmail.com", "trashmail.com");
    private static final List<String> EXTERNAL_TEST_DOMAIN_SUFFIXES = List.of(
            ".example", ".example.com", ".example.org", ".example.net", ".test");
    private static final Pattern EXTERNAL_TEST_NAME_PATTERN = Pattern.compile("^(?:probe|test|fake|mock|smoke|demo)(?:[._+-]|\\d|$)", Pattern.CASE_INSENSITIVE);
    private static final Pattern TEST_PHONE_PATTERN = Pattern.compile("^(?:1380000|1390000|1880000|1990000)\\d{4}$");

    private final String bridgeUrl;
    private final String bridgeSecret;
    private final String botToken;
    private final String chatId;
    private final String adminUrl;
    private final String pulseConversionUrl;
    private final String pulseApiKey;
    private final JdbcTemplate jdbcTemplate;
    private final HttpClient httpClient;
    private final HttpClient pulseHttpClient;
    private final Executor asyncExecutor;
    private final ExecutorService ownedExecutor;
    private final ConcurrentHashMap<String, Long> cooldownMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Map<String, String>> orderAttributionCache = new ConcurrentHashMap<>();

    /**
     * Spring 容器注入构造函数，读取 {@code tianwen.ops.*} 配置并绑定可选 {@link JdbcTemplate}。
     *
     * @param bridgeUrl Ops Bridge 根地址
     * @param bridgeSecret Ops Bridge 共享鉴权密钥
     * @param botToken 直连降级 Telegram Bot Token
     * @param chatId 直连降级目标频道/群组 ID
     * @param adminUrl 天问后台直达链接
     * @param jdbcTemplateProvider Spring 可选 JdbcTemplate 提供器
     */
    @Autowired
    public TianwenOpsAlertService(
            @Value("${tianwen.ops.bridge-url:}") String bridgeUrl,
            @Value("${tianwen.ops.bridge-secret:}") String bridgeSecret,
            @Value("${tianwen.ops.bot-token:}") String botToken,
            @Value("${tianwen.ops.chat-id:}") String chatId,
            @Value("${tianwen.ops.admin-url:https://sports-admin.kitspry.com}") String adminUrl,
            @Value("${tianwen.ops.pulse-conversion-url:https://kitspry.com/api/pulse/conversion}") String pulseConversionUrl,
            @Value("${tianwen.ops.pulse-api-key:}") String pulseApiKey,
            ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this(
                bridgeUrl,
                bridgeSecret,
                botToken,
                chatId,
                adminUrl,
                pulseConversionUrl,
                pulseApiKey,
                jdbcTemplateProvider == null ? null : jdbcTemplateProvider.getIfAvailable(),
                null);
    }

    /**
     * 供单元测试构造的显式依赖版本，允许传入自定义 {@link Executor} 与 {@link JdbcTemplate}。
     *
     * @param bridgeUrl Ops Bridge 根地址
     * @param bridgeSecret Ops Bridge 共享鉴权密钥
     * @param botToken 直连降级 Telegram Bot Token
     * @param chatId 直连降级目标频道/群组 ID
     * @param adminUrl 天问后台直达链接
     * @param jdbcTemplate 数据源 JdbcTemplate，可为 null
     * @param customExecutor 自定义异步执行器，为 null 时创建守护线程池
     */
    TianwenOpsAlertService(
            String bridgeUrl,
            String bridgeSecret,
            String botToken,
            String chatId,
            String adminUrl,
            JdbcTemplate jdbcTemplate,
            Executor customExecutor) {
        this(
                bridgeUrl,
                bridgeSecret,
                botToken,
                chatId,
                adminUrl,
                DEFAULT_PULSE_CONVERSION_URL,
                "",
                jdbcTemplate,
                customExecutor);
    }

    /**
     * 完整显式依赖构造函数，供主注入入口与 Pulse 转化回传单元测试调用。
     *
     * @param bridgeUrl Ops Bridge 根地址
     * @param bridgeSecret Ops Bridge 共享鉴权密钥
     * @param botToken 直连降级 Telegram Bot Token
     * @param chatId 直连降级目标频道/群组 ID
     * @param adminUrl 天问后台直达链接
     * @param pulseConversionUrl Pulse 服务端实单回传接口地址
     * @param pulseApiKey Pulse 服务端共享密钥
     * @param jdbcTemplate 数据源 JdbcTemplate，可为 null
     * @param customExecutor 自定义异步执行器，为 null 时创建守护线程池
     */
    TianwenOpsAlertService(
            String bridgeUrl,
            String bridgeSecret,
            String botToken,
            String chatId,
            String adminUrl,
            String pulseConversionUrl,
            String pulseApiKey,
            JdbcTemplate jdbcTemplate,
            Executor customExecutor) {
        this.bridgeUrl = resolveConfig(bridgeUrl, "OPS_BRIDGE_URL");
        this.bridgeSecret = resolveConfig(bridgeSecret, "OPS_BRIDGE_SECRET");
        this.botToken = resolveConfig(botToken, "TG_REPORT_BOT_TOKEN");
        String resolvedChat = resolveConfig(chatId, "TG_REPORT_CHAT_ID");
        if (resolvedChat.isEmpty()) {
            resolvedChat = resolveFirstCommaToken(System.getenv("TG_REPORT_CHAT_IDS"));
        }
        this.chatId = resolvedChat;
        String resolvedAdmin = resolveConfig(adminUrl, "TIANWEN_ADMIN_URL");
        this.adminUrl = resolvedAdmin.isEmpty() ? "https://sports-admin.kitspry.com" : resolvedAdmin;
        String resolvedPulseUrl = resolveConfig(pulseConversionUrl, "PULSE_CONVERSION_URL");
        this.pulseConversionUrl = resolvedPulseUrl.isEmpty() ? DEFAULT_PULSE_CONVERSION_URL : resolvedPulseUrl;
        this.pulseApiKey = resolveConfig(pulseApiKey, "PULSE_API_KEY");
        this.jdbcTemplate = jdbcTemplate;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(6))
                .build();
        this.pulseHttpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
        if (customExecutor != null) {
            this.ownedExecutor = null;
            this.asyncExecutor = customExecutor;
        } else {
            this.ownedExecutor = Executors.newFixedThreadPool(2, runnable -> {
                Thread t = new Thread(runnable, "tianwen-ops-alert");
                t.setDaemon(true);
                return t;
            });
            this.asyncExecutor = this.ownedExecutor;
        }
    }

    /** 应用销毁时释放守护线程池资源。 */
    @PreDestroy
    public void shutdown() {
        if (ownedExecutor != null) {
            ownedExecutor.shutdownNow();
        }
    }

    /**
     * 判断账号是否属于内部自动化冒烟专用账号（仅内部冒烟静默跳过，外部测试号照常推送）。
     *
     * @param raw 原始手机号或邮箱字符串
     * @return 属于内部冒烟账号时返回 true
     */
    static boolean isInternalSmokeAccount(String raw) {
        String value = trimToEmpty(raw).toLowerCase(Locale.ROOT);
        int atIdx = value.lastIndexOf('@');
        if (atIdx <= 0 || atIdx >= value.length() - 1) {
            return false;
        }
        String local = value.substring(0, atIdx);
        String domain = value.substring(atIdx + 1).replaceAll("\\.+$", "");
        if (domain.isEmpty()) {
            return false;
        }
        if (INTERNAL_SMOKE_DOMAINS.contains(domain)) {
            return true;
        }
        for (String suffix : INTERNAL_SMOKE_DOMAIN_SUFFIXES) {
            if (domain.endsWith(suffix)) {
                return true;
            }
        }
        return OWN_PROJECT_DOMAINS.contains(domain) && OWN_DOMAIN_TEST_PREFIX.matcher(local).find();
    }

    /**
     * 判断注册账号是否具有外部测试域名、一次性邮箱或连号测试号段特征。
     *
     * @param raw 手机号或邮箱字符串
     * @return 命中外部疑似测试特征时返回 true
     */
    static boolean isExternalSuspectTestAccount(String raw) {
        String value = trimToEmpty(raw).toLowerCase(Locale.ROOT);
        if (value.isEmpty() || isInternalSmokeAccount(value)) {
            return false;
        }
        if (TEST_PHONE_PATTERN.matcher(value).matches()) {
            return true;
        }
        int atIdx = value.lastIndexOf('@');
        if (atIdx > 0 && atIdx < value.length() - 1) {
            String local = value.substring(0, atIdx);
            String domain = value.substring(atIdx + 1).replaceAll("\\.+$", "");
            if (EXTERNAL_TEST_DOMAINS.contains(domain)) {
                return true;
            }
            for (String suffix : EXTERNAL_TEST_DOMAIN_SUFFIXES) {
                if (domain.endsWith(suffix)) {
                    return true;
                }
            }
            return EXTERNAL_TEST_NAME_PATTERN.matcher(local).find();
        }
        return EXTERNAL_TEST_NAME_PATTERN.matcher(value).find();
    }

    /**
     * 在新用户注册成功并提交事务后异步推送运营通知卡片；外部疑似测试号照常推送并标注。
     *
     * @param user 新注册用户实体
     * @param channel 注册渠道（如 Google SSO、手机号注册）
     */
    public void notifyUserRegistered(TianwenH5User user, String channel) {
        if (user == null || user.getId() == null) {
            return;
        }
        if (isInternalSmokeAccount(user.getPhone())) {
            return;
        }
        boolean suspectTest = isExternalSuspectTestAccount(user.getPhone());
        String ch = trimToEmpty(channel);
        if (ch.isEmpty()) {
            ch = "手机号注册";
        }
        String masked = maskAccount(user.getPhone());
        int freeViews = user.getFreeViewsRemaining() == null ? 0 : user.getFreeViewsRemaining();
        String nowBj = nowBeijing();
        Map<String, Object> visitorContext = extractCurrentVisitorContext();
        String title = suspectTest
                ? "🆕 【天问体育｜新用户注册 · 🧪 疑似测试号】"
                : "🆕 【天问体育｜新用户注册】";
        String banner = suspectTest
                ? "新会员注册成功（" + ch + " · 🧪 疑似外部测试/脚本）"
                : "新会员注册成功（" + ch + "）";
        List<String> lines = List.of(
                "• <b>所属系统：</b>天问体育 AI（<code>sports.kitspry.com</code>）",
                "• <b>用户编号：</b><code>#" + user.getId() + "</code>" + (suspectTest ? " · <b>🧪 疑似测试号</b>" : ""),
                "• <b>会员账号：</b><code>" + htmlEsc(masked) + "</code>",
                "",
                "• <b>注册渠道：</b>" + htmlEsc(ch),
                "• <b>初始赠送：</b><code>7 天全站免解锁直看</code>",
                "• <b>注册时间：</b><code>" + nowBj + "</code>（北京时间）");
        dispatchAfterCommit(
                title,
                banner,
                lines,
                "tianwen:reg:" + user.getId(),
                3600,
                visitorContext);
    }

    /**
     * 在高频批量注册或异常注册被防刷机制拦截时推送运维告警（同 IP 同原因 10 分钟冷却）。
     *
     * @param account 尝试注册的手机号或账号
     * @param clientIp 客户端真实 IP
     * @param reason 拦截原因说明
     */
    public void notifyRegisterBlocked(String account, String clientIp, String reason) {
        if (isInternalSmokeAccount(account)) {
            return;
        }
        String safeIp = trimToEmpty(clientIp).isEmpty() ? "未知IP" : trimToEmpty(clientIp);
        String safeReason = trimToEmpty(reason).isEmpty() ? "触发注册频率限制" : trimToEmpty(reason);
        Map<String, Object> visitorContext = extractCurrentVisitorContext();
        List<String> lines = List.of(
                "• <b>所属系统：</b>天问体育 AI（<code>sports.kitspry.com</code>）",
                "• <b>拦截原因：</b>" + htmlEsc(safeReason),
                "• <b>请求账号：</b><code>" + htmlEsc(maskAccount(account)) + "</code>",
                "• <b>来源 IP：</b><code>" + htmlEsc(safeIp) + "</code>",
                "• <b>拦截时间：</b><code>" + nowBeijing() + "</code>（北京时间）");
        dispatchAfterCommit(
                "🛡️ 【天问体育｜高频批量注册已被拦截】",
                "已拦截异常注册尝试（" + safeIp + "）",
                lines,
                "tianwen:reg_block:" + safeIp + ":" + safeReason.hashCode(),
                600,
                visitorContext);
    }

    /**
     * 在当前请求线程中同步提取访客 IP、地区头、UA、语种与页面来源，供异步桥接推送使用。
     */
    private Map<String, Object> extractCurrentVisitorContext() {
        try {
            RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
            if (!(attrs instanceof ServletRequestAttributes sra)) {
                return null;
            }
            HttpServletRequest req = sra.getRequest();
            if (req == null) {
                return null;
            }
            String cfIp = trimToEmpty(req.getHeader("CF-Connecting-IP"));
            String xff = trimToEmpty(req.getHeader("X-Forwarded-For"));
            String clientIp = !cfIp.isEmpty() ? cfIp : (!xff.isEmpty() ? xff.split(",")[0].trim() : trimToEmpty(req.getRemoteAddr()));
            Map<String, Object> ctx = new LinkedHashMap<>();
            if (!clientIp.isEmpty()) ctx.put("clientIp", clientIp);
            String cfCountry = trimToEmpty(req.getHeader("CF-IPCountry"));
            if (!cfCountry.isEmpty()) ctx.put("cfCountry", cfCountry.toUpperCase(Locale.ROOT));
            String ua = trimToEmpty(req.getHeader("User-Agent"));
            if (!ua.isEmpty()) ctx.put("userAgent", ua);
            String lang = trimToEmpty(req.getHeader("Accept-Language"));
            if (!lang.isEmpty()) ctx.put("acceptLanguage", lang);
            String ref = trimToEmpty(req.getHeader("Referer"));
            if (!ref.isEmpty()) ctx.put("referer", ref);
            String uri = trimToEmpty(req.getRequestURI());
            if (!uri.isEmpty()) ctx.put("entryUrl", uri);
            String fromParam = trimToEmpty(req.getParameter("from"));
            if (fromParam.isEmpty()) fromParam = trimToEmpty(req.getParameter("ref"));
            if (!fromParam.isEmpty()) ctx.put("fromParam", fromParam);
            String utm = trimToEmpty(req.getParameter("utm_source"));
            if (!utm.isEmpty()) ctx.put("utmSource", utm);
            return ctx.isEmpty() ? null : ctx;
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * 在链上收银订单创建成功后异步推送待支付跟单通知卡片。
     *
     * @param order 已创建的支付订单实体
     * @param user 下单用户实体
     */
    public void notifyOrderCreated(TianwenPayOrder order, TianwenH5User user) {
        if (order == null || trimToEmpty(order.getMchOrderNo()).isEmpty()) {
            return;
        }
        cacheOrderAttribution(order.getMchOrderNo(), extractCurrentPulseAttribution());
        String planLabel = describeOrderPlan(order);
        String usd = formatAmount(order.getUsdAmount(), order.getExpectedAmount());
        String coin = nonEmptyOrDefault(order.getCoin(), "USDT");
        String chain = nonEmptyOrDefault(order.getChainKey(), "auto").toUpperCase(Locale.ROOT);
        String acct = user == null ? "用户" : maskAccount(user.getPhone());
        Long uid = user != null && user.getId() != null ? user.getId() : order.getUserId();
        String nowBj = nowBeijing();

        List<String> lines = List.of(
                "• <b>所属系统：</b>天问体育 AI（<code>sports.kitspry.com</code>）",
                "• <b>会员账号：</b><code>#" + (uid == null ? "-" : uid) + " / " + htmlEsc(acct) + "</code>",
                "",
                "• <b>订单编号：</b><code>" + htmlEsc(order.getMchOrderNo()) + "</code>",
                "• <b>订单类型：</b>" + htmlEsc(planLabel),
                "• <b>应付金额：</b><code>" + htmlEsc(usd) + " " + htmlEsc(coin) + "</code>（通道：" + htmlEsc(chain) + "）",
                "• <b>下单时间：</b><code>" + nowBj + "</code>（北京时间）");
        String orderAlertKey = "tianwen:order_created:u:" + (uid == null ? order.getMchOrderNo() : uid);
        dispatchAfterCommit(
                "🧾 【天问体育｜收银订单创建】",
                planLabel + " · 待支付 " + usd + " " + coin + "（" + chain + "）",
                lines,
                orderAlertKey,
                60,
                extractCurrentVisitorContext());
    }

    /**
     * 在链上回调确认支付或 U 钱包余额秒付履约完成后异步推送到账通知卡片。
     *
     * @param order 已支付订单实体
     * @param user 付款用户实体
     * @param payChannel 支付通道说明（如 链上实付 / U钱包秒付）
     */
    public void notifyOrderPaid(TianwenPayOrder order, TianwenH5User user, String payChannel) {
        if (order == null || trimToEmpty(order.getMchOrderNo()).isEmpty()) {
            return;
        }
        String planLabel = describeOrderPlan(order);
        String paidAmt = formatAmount(order.getUsdAmount(), nonEmptyOrDefault(order.getActualAmount(), order.getExpectedAmount()));
        String coin = nonEmptyOrDefault(order.getCoin(), "USDT");
        String chain = nonEmptyOrDefault(order.getChainKey(), "auto").toUpperCase(Locale.ROOT);
        String channelText = nonEmptyOrDefault(payChannel, chain);
        String acct = user == null ? "用户" : maskAccount(user.getPhone());
        Long uid = user != null && user.getId() != null ? user.getId() : order.getUserId();
        String nowBj = nowBeijing();

        List<String> lines = List.of(
                "• <b>所属系统：</b>天问体育 AI（<code>sports.kitspry.com</code>）",
                "• <b>会员账号：</b><code>#" + (uid == null ? "-" : uid) + " / " + htmlEsc(acct) + "</code>",
                "",
                "• <b>订单编号：</b><code>" + htmlEsc(order.getMchOrderNo()) + "</code>",
                "• <b>履约权益：</b>" + htmlEsc(planLabel),
                "• <b>支付通道：</b>" + htmlEsc(channelText),
                "• <b>实付金额：</b><code>" + htmlEsc(paidAmt) + " " + htmlEsc(coin) + "</code>",
                "• <b>到账时间：</b><code>" + nowBj + "</code>（北京时间）");
        dispatchAfterCommit(
                "💰 【天问体育｜支付到账履约】",
                planLabel + " · 实收 " + paidAmt + " " + coin + "（" + channelText + "）",
                lines,
                "tianwen:order_paid:" + order.getMchOrderNo(),
                86400);
    }

    /**
     * 在订单事务提交后异步向 {@code kitspry-pulse} 服务端实单回传接口发送防伪造转化事件。
     *
     * <p>调用采用独立守护线程池与 3 秒超时控制，任何网络或响应异常仅记日志而不抛出。
     *
     * @param order 已确认履约的支付订单实体
     * @param user 付款用户实体，可为 null
     * @param amountUsd 实际确认入账的 USD/USDT 金额
     */
    public void sendPulseConversionAsync(TianwenPayOrder order, TianwenH5User user, BigDecimal amountUsd) {
        if (order == null || trimToEmpty(order.getMchOrderNo()).isEmpty()) {
            return;
        }
        if (pulseConversionUrl.isEmpty() || (pulseApiKey.isEmpty() && bridgeSecret.isEmpty())) {
            return;
        }
        Map<String, String> reqAttr = extractCurrentPulseAttribution();
        Map<String, String> cachedAttr = orderAttributionCache.remove(trimToEmpty(order.getMchOrderNo()));
        Map<String, String> mergedAttr = mergeAttribution(reqAttr, cachedAttr);
        try {
            asyncExecutor.execute(() -> sendPulseConversionSync(order, user, amountUsd, mergedAttr));
        } catch (Exception e) {
            log.warn("提交 Pulse 实单回传异步任务失败: mchOrderNo={}, reason={}",
                    order.getMchOrderNo(), e.getMessage());
        }
    }

    /**
     * 同步执行单次 {@code POST /api/pulse/conversion} HTTP 回传，供异步任务与单元测试调用。
     *
     * @param order 已确认履约的支付订单实体
     * @param user 付款用户实体，可为 null
     * @param amountUsd 实际确认的 USD/USDT 金额
     * @param attribution 首触归因与会话上下文映射，可为 null
     * @return 服务端返回 2xx 时返回 {@code true}，跳过或失败时返回 {@code false}
     */
    boolean sendPulseConversionSync(
            TianwenPayOrder order,
            TianwenH5User user,
            BigDecimal amountUsd,
            Map<String, String> attribution) {
        if (order == null || trimToEmpty(order.getMchOrderNo()).isEmpty()) {
            return false;
        }
        if (pulseConversionUrl.isEmpty() || (pulseApiKey.isEmpty() && bridgeSecret.isEmpty())) {
            return false;
        }
        try {
            BigDecimal resolvedUsd = resolveConversionUsd(order, amountUsd);
            Long uid = user != null && user.getId() != null ? user.getId() : order.getUserId();
            String account = user == null ? "" : trimToEmpty(user.getPhone());
            String plan = nonEmptyOrDefault(order.getPlanCode(), trimToEmpty(order.getOrderType()));
            String title = nonEmptyOrDefault(order.getTitle(), describeOrderPlan(order));
            String currency = nonEmptyOrDefault(order.getCoin(), "USDT");
            String chainKey = nonEmptyOrDefault(order.getChainKey(), "auto");

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("site", "sports.kitspry.com");
            body.put("orderNo", trimToEmpty(order.getMchOrderNo()));
            body.put("plan", plan);
            body.put("title", title);
            body.put("amount", resolvedUsd);
            body.put("amountUsd", resolvedUsd);
            body.put("amountCny", 0);
            body.put("currency", currency);
            body.put("chainKey", chainKey);
            body.put("uid", uid == null ? "" : String.valueOf(uid));
            body.put("account", account);
            body.put("sid", attrVal(attribution, "sid"));
            body.put("utmSource", attrVal(attribution, "utmSource"));
            body.put("utmMedium", attrVal(attribution, "utmMedium"));
            body.put("utmCampaign", attrVal(attribution, "utmCampaign"));
            body.put("referer", attrVal(attribution, "referer"));
            body.put("from", attrVal(attribution, "from"));
            body.put("lang", attrVal(attribution, "lang"));
            body.put("isSandbox", Boolean.FALSE);

            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(pulseConversionUrl))
                    .timeout(Duration.ofSeconds(3))
                    .header("Content-Type", "application/json");
            if (!pulseApiKey.isEmpty()) {
                reqBuilder.header("x-pulse-key", pulseApiKey);
            }
            if (!bridgeSecret.isEmpty()) {
                reqBuilder.header("x-ops-bridge-key", bridgeSecret);
            }
            HttpRequest req = reqBuilder
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.toJSONString(body), StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> resp = pulseHttpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                log.warn("Pulse 实单回传返回异常状态: status={}, orderNo={}",
                        resp.statusCode(), order.getMchOrderNo());
                return false;
            }
            return true;
        } catch (Exception e) {
            log.warn("Pulse 实单回传异常（已忽略不阻断主流程）: orderNo={}, reason={}",
                    order.getMchOrderNo(), e.getMessage());
            return false;
        }
    }

    private BigDecimal resolveConversionUsd(TianwenPayOrder order, BigDecimal explicitUsd) {
        if (explicitUsd != null && explicitUsd.compareTo(BigDecimal.ZERO) > 0) {
            return explicitUsd;
        }
        String actualRaw = trimToEmpty(order.getActualAmount());
        if (!actualRaw.isEmpty()) {
            try {
                BigDecimal parsed = new BigDecimal(actualRaw);
                if (parsed.compareTo(BigDecimal.ZERO) > 0) {
                    return parsed;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        if (order.getUsdAmount() != null && order.getUsdAmount().compareTo(BigDecimal.ZERO) > 0) {
            return order.getUsdAmount();
        }
        return BigDecimal.ZERO;
    }

    private void cacheOrderAttribution(String mchOrderNo, Map<String, String> attr) {
        String key = trimToEmpty(mchOrderNo);
        if (key.isEmpty() || attr == null || attr.isEmpty()) {
            return;
        }
        if (orderAttributionCache.size() >= MAX_ATTRIBUTION_CACHE) {
            orderAttributionCache.clear();
        }
        orderAttributionCache.put(key, attr);
    }

    private Map<String, String> extractCurrentPulseAttribution() {
        Map<String, String> out = new LinkedHashMap<>();
        try {
            RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
            if (!(attrs instanceof ServletRequestAttributes sra)) {
                return out;
            }
            HttpServletRequest req = sra.getRequest();
            if (req == null) {
                return out;
            }
            String ref = trimToEmpty(req.getHeader("Referer"));
            if (!ref.isEmpty()) {
                out.put("referer", ref);
            }
            String acceptLang = trimToEmpty(req.getHeader("Accept-Language"));
            if (!acceptLang.isEmpty()) {
                String lower = acceptLang.toLowerCase(Locale.ROOT);
                if (lower.startsWith("zh")) out.put("lang", "zh");
                else if (lower.startsWith("es")) out.put("lang", "es");
                else if (lower.startsWith("ja")) out.put("lang", "ja");
                else if (lower.startsWith("ko")) out.put("lang", "ko");
                else if (lower.startsWith("pt")) out.put("lang", "pt");
                else if (lower.startsWith("en")) out.put("lang", "en");
            }
            Cookie[] cookies = req.getCookies();
            if (cookies != null) {
                for (Cookie c : cookies) {
                    if (c == null) continue;
                    String name = trimToEmpty(c.getName());
                    String val = trimToEmpty(c.getValue());
                    if (val.isEmpty()) continue;
                    if ("ks_pulse_sid".equals(name)) {
                        out.put("sid", val);
                    } else if ("ks_ft".equals(name)) {
                        parseFirstTouchCookie(val, out);
                    }
                }
            }
            String fromParam = trimToEmpty(req.getParameter("from"));
            if (fromParam.isEmpty()) fromParam = trimToEmpty(req.getParameter("ref"));
            if (!fromParam.isEmpty() && !out.containsKey("from")) {
                out.put("from", fromParam);
            }
            String utmSrc = trimToEmpty(req.getParameter("utm_source"));
            if (!utmSrc.isEmpty() && !out.containsKey("utmSource")) {
                out.put("utmSource", utmSrc);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private void parseFirstTouchCookie(String rawCookieVal, Map<String, String> out) {
        try {
            String decoded = URLDecoder.decode(rawCookieVal, StandardCharsets.UTF_8);
            JSONObject obj = JSON.parseObject(decoded);
            if (obj == null) {
                return;
            }
            putIfNonEmpty(out, "utmSource", obj.getString("utmSource"));
            putIfNonEmpty(out, "utmMedium", obj.getString("utmMedium"));
            putIfNonEmpty(out, "utmCampaign", obj.getString("utmCampaign"));
            putIfNonEmpty(out, "referer", obj.getString("referer"));
            putIfNonEmpty(out, "from", obj.getString("from"));
            putIfNonEmpty(out, "lang", obj.getString("lang"));
        } catch (Exception ignored) {
        }
    }

    private static Map<String, String> mergeAttribution(
            Map<String, String> primary, Map<String, String> fallback) {
        Map<String, String> merged = new LinkedHashMap<>();
        if (fallback != null) {
            merged.putAll(fallback);
        }
        if (primary != null) {
            for (Map.Entry<String, String> e : primary.entrySet()) {
                if (e.getValue() != null && !e.getValue().trim().isEmpty()) {
                    merged.put(e.getKey(), e.getValue().trim());
                }
            }
        }
        return merged;
    }

    private static void putIfNonEmpty(Map<String, String> map, String key, String val) {
        String clean = trimToEmpty(val);
        if (!clean.isEmpty()) {
            map.put(key, clean);
        }
    }

    private static String attrVal(Map<String, String> attr, String key) {
        if (attr == null) return "";
        return trimToEmpty(attr.get(key));
    }

    /**
     * 在用户提交 U 钱包提现申请并扣减余额后异步推送待审核通知卡片。
     *
     * @param order 提现申请单实体
     * @param user 申请人实体
     */
    public void notifyWithdrawRequested(TianwenWithdrawOrder order, TianwenH5User user) {
        if (order == null || trimToEmpty(order.getWithdrawNo()).isEmpty()) {
            return;
        }
        String coin = nonEmptyOrDefault(order.getCoin(), "USDT");
        String chain = nonEmptyOrDefault(order.getChainKey(), "tron").toUpperCase(Locale.ROOT);
        String amount = formatAmount(order.getAmount(), "0");
        String fee = formatAmount(order.getFee(), "0");
        String net = formatAmount(order.getNetAmount(), "0");
        String acct = user == null ? "用户" : maskAccount(user.getPhone());
        Long uid = user != null && user.getId() != null ? user.getId() : order.getUserId();
        String nowBj = nowBeijing();

        List<String> lines = List.of(
                "• <b>所属系统：</b>天问体育 AI（<code>sports.kitspry.com</code>）",
                "• <b>会员账号：</b><code>#" + (uid == null ? "-" : uid) + " / " + htmlEsc(acct) + "</code>",
                "",
                "• <b>提现单号：</b><code>" + htmlEsc(order.getWithdrawNo()) + "</code>",
                "• <b>提现网络：</b><code>" + htmlEsc(chain) + "</code>",
                "• <b>收款地址：</b><code>" + htmlEsc(maskAddress(order.getToAddress())) + "</code>",
                "• <b>申请金额：</b><code>" + htmlEsc(amount) + " " + htmlEsc(coin) + "</code>（手续费 " + htmlEsc(fee) + "，实到 " + htmlEsc(net) + "）",
                "• <b>申请时间：</b><code>" + nowBj + "</code>（北京时间）");
        String withdrawAlertKey = "tianwen:withdraw:u:" + (uid == null ? order.getWithdrawNo() : uid);
        dispatchAfterCommit(
                "💸 【天问体育｜U钱包提现申请】",
                "申请提现 " + amount + " " + coin + "（" + chain + " · 实到 " + net + "）",
                lines,
                withdrawAlertKey,
                120,
                extractCurrentVisitorContext());
    }

    /**
     * 在管理员完成提现审核（通过/放款/驳回退回余额）后异步推送私密运营通知卡片。
     *
     * @param withdrawNo 提现单号
     * @param userId 用户 ID
     * @param userAccount 用户账号（手机号或邮箱）
     * @param amount 提现申请金额
     * @param coin 币种（如 USDT）
     * @param chainKey 公链标识
     * @param nextStatus 审核后状态（APPROVED / PAID / REJECTED）
     * @param adminActor 审核管理员邮箱
     * @param txHash 放款链上交易哈希（可为空）
     * @param remark 审核备注（可为空）
     */
    public void notifyWithdrawReviewed(
            String withdrawNo,
            Long userId,
            String userAccount,
            BigDecimal amount,
            String coin,
            String chainKey,
            String nextStatus,
            String adminActor,
            String txHash,
            String remark) {
        String safeNo = trimToEmpty(withdrawNo);
        if (safeNo.isEmpty()) {
            return;
        }
        String statusUpper = nonEmptyOrDefault(nextStatus, "APPROVED").toUpperCase(Locale.ROOT);
        String actionLabel = "REJECTED".equals(statusUpper)
                ? "已驳回并退回余额"
                : ("PAID".equals(statusUpper) ? "已确认放款" : "审核已通过");
        String safeCoin = nonEmptyOrDefault(coin, "USDT");
        String safeChain = nonEmptyOrDefault(chainKey, "tron").toUpperCase(Locale.ROOT);
        String safeAmt = formatAmount(amount, "0");
        String safeAcct = maskAccount(userAccount);
        String safeAdmin = nonEmptyOrDefault(adminActor, "admin");
        List<String> lines = new ArrayList<>();
        lines.add("• <b>所属系统：</b>天问体育 AI（<code>sports-admin.kitspry.com</code>）");
        lines.add("• <b>提现单号：</b><code>" + htmlEsc(safeNo) + "</code>");
        lines.add("• <b>会员账号：</b><code>#" + (userId == null ? "-" : userId) + " / " + htmlEsc(safeAcct) + "</code>");
        lines.add("");
        lines.add("• <b>审核结果：</b>" + htmlEsc(actionLabel));
        lines.add("• <b>提现金额：</b><code>" + htmlEsc(safeAmt) + " " + htmlEsc(safeCoin) + "</code>（" + htmlEsc(safeChain) + "）");
        if (!trimToEmpty(txHash).isEmpty()) {
            lines.add("• <b>交易哈希：</b><code>" + htmlEsc(maskAddress(txHash)) + "</code>");
        }
        if (!trimToEmpty(remark).isEmpty()) {
            lines.add("• <b>审核备注：</b>" + htmlEsc(trimToEmpty(remark)));
        }
        lines.add("• <b>操作人员：</b><code>" + htmlEsc(safeAdmin) + "</code>");
        lines.add("• <b>审核时间：</b><code>" + nowBeijing() + "</code>（北京时间）");
        String title = "REJECTED".equals(statusUpper)
                ? "🟠 💸 ✦ 天问体育 · 提现已驳回退款 ✦"
                : "🟢 🎉 ✿ 天问体育 · 提现审核完成 ✿";
        dispatchAfterCommit(
                title,
                actionLabel + " · " + safeAmt + " " + safeCoin + "（" + safeNo + "）",
                lines,
                "tianwen:withdraw_review:" + safeNo + ":" + statusUpper,
                60);
    }

    /**
     * 在后端捕获未预期 HTTP 500 运行时异常时发送节流 Telegram 告警（同接口同异常类型 5 分钟冷却）。
     *
     * @param method HTTP 请求方法
     * @param requestUri 请求路径
     * @param clientIp 客户端真实 IP
     * @param ex 捕获到的异常实例
     */
    public void notifyServerError(String method, String requestUri, String clientIp, Throwable ex) {
        if (!isDispatchConfigured() || ex == null) {
            return;
        }
        String safeMethod = nonEmptyOrDefault(method, "REQ").toUpperCase(Locale.ROOT);
        String safeUri = nonEmptyOrDefault(requestUri, "/");
        String exClass = ex.getClass().getSimpleName();
        String exMsg = trimToEmpty(ex.getMessage());
        if (exMsg.length() > 260) {
            exMsg = exMsg.substring(0, 260) + "...";
        }
        String reqCountry = "";
        String reqUa = "";
        String reqReferer = "";
        String reqQuery = "";
        try {
            RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
            if (attrs instanceof ServletRequestAttributes sra) {
                HttpServletRequest req = sra.getRequest();
                if (req != null) {
                    reqCountry = trimToEmpty(req.getHeader("CF-IPCountry"));
                    reqUa = abbreviateText(trimToEmpty(req.getHeader("User-Agent")), 120);
                    reqReferer = abbreviateText(trimToEmpty(req.getHeader("Referer")), 120);
                    reqQuery = abbreviateText(trimToEmpty(req.getQueryString()), 100);
                }
            }
        } catch (Exception ignored) {
            // 非 Web 请求上下文时忽略请求头提取
        }
        String fullPath = reqQuery.isEmpty() ? safeUri : (safeUri + "?" + reqQuery);
        String alertKey = "tianwen:http500:" + safeMethod + ":" + safeUri + ":" + exClass;
        List<String> lines = new ArrayList<>();
        lines.add("• <b>所属系统：</b>天问体育 AI（<code>sports.kitspry.com</code>）");
        lines.add("• <b>请求接口：</b><code>" + htmlEsc(safeMethod + " " + fullPath) + "</code>");
        lines.add("• <b>异常类型：</b><code>" + htmlEsc(exClass) + "</code>");
        if (!exMsg.isEmpty()) {
            lines.add("• <b>异常摘要：</b>" + htmlEsc(exMsg));
        }
        if (!trimToEmpty(clientIp).isEmpty()) {
            lines.add("• <b>来源 IP：</b><code>" + htmlEsc(trimToEmpty(clientIp)) + "</code>"
                    + (reqCountry.isEmpty() ? "" : "（地区：" + htmlEsc(reqCountry) + "）"));
        }
        if (!reqUa.isEmpty()) {
            lines.add("• <b>访客终端：</b><code>" + htmlEsc(reqUa) + "</code>");
        }
        if (!reqReferer.isEmpty()) {
            lines.add("• <b>来源页面：</b>" + htmlEsc(reqReferer));
        }
        lines.add("• <b>发生时间：</b><code>" + nowBeijing() + "</code>（北京时间）");
        dispatchAfterCommit(
                "🔴 🛠️ ✦ 天问体育 · 后端 500 异常告警 ✦",
                safeMethod + " " + safeUri + " · " + exClass,
                lines,
                alertKey,
                300);
    }

    /**
     * 在真实用户在观赛圈发帖、评论或阵营投票后异步推送私密运营通知卡片。
     *
     * @param actionType 互动动作名称（如 观赛圈发帖 / 观赛圈评论 / 阵营投票 / 赛事讨论）
     * @param user 发起互动的 H5 用户实体
     * @param targetSummary 关联赛事或动态摘要
     * @param content 互动正文片段（可为空）
     */
    public void notifyCommunityUserActivity(
            String actionType, TianwenH5User user, String targetSummary, String content) {
        if (user == null || user.getId() == null) {
            return;
        }
        String safeAction = nonEmptyOrDefault(actionType, "观赛圈互动");
        String acct = maskAccount(user.getPhone());
        String displayName = trimToEmpty(user.getNickname());
        if (displayName.isEmpty()) {
            displayName = acct;
        }
        String targetText = nonEmptyOrDefault(targetSummary, "观赛圈");
        String snippet = abbreviateText(content, 400);
        String nowBj = nowBeijing();

        List<String> lines = new ArrayList<>();
        lines.add("• <b>所属系统：</b>天问体育 AI（<code>sports.kitspry.com</code>）");
        lines.add("• <b>会员账号：</b><code>#" + user.getId() + " / " + htmlEsc(acct) + "</code>（"
                + htmlEsc(displayName) + "）");
        lines.add("");
        lines.add("• <b>互动类型：</b>" + htmlEsc(safeAction));
        lines.add("• <b>关联目标：</b>" + htmlEsc(targetText));
        if (!snippet.isEmpty()) {
            lines.add("• <b>互动内容：</b>" + htmlEsc(snippet));
        }
        lines.add("• <b>互动时间：</b><code>" + nowBj + "</code>（北京时间）");

        String dedupKey = "tianwen:community:user:" + user.getId() + ":" + safeAction;
        dispatchAfterCommit(
                "💬 [真实用户互动] 【天问体育｜观赛圈" + safeAction + "】",
                "[真实用户互动] " + acct + " " + safeAction,
                lines,
                dedupKey,
                60,
                extractCurrentVisitorContext());
    }

    /**
     * 记录官方战报动态入库日志。
     * 官方战报动态已并入每日统一汇总日报展示，不再逐条触发即时 Telegram 通知。
     *
     * @param post 已入库的官方战报动态实体
     */
    public void notifyCommunityOfficialPost(TianwenCommunityPost post) {
        if (post == null) {
            return;
        }
        String postType = trimToEmpty(post.getPostType());
        String matchRef = trimToEmpty(post.getMatchId());
        log.debug("官方战报动态已入库并归入统一日报汇总：type={} matchId={} id={}", postType, matchRef, post.getId());
    }

    /**
     * 规整并按较大阈值截断动态正文预览，避免常规帖子摘要出现不必要省略号。
     *
     * @param raw    原始正文
     * @param maxLen 最大展示长度，低于 320 时按 320 处理
     * @return 单行规整后的预览文本
     */
    private static String abbreviateText(String raw, int maxLen) {
        String clean = trimToEmpty(raw).replaceAll("[\\r\\n]+", " ");
        int effectiveMax = Math.max(maxLen, 320);
        if (clean.length() <= effectiveMax) {
            return clean;
        }
        return clean.substring(0, effectiveMax) + "...";
    }

    /**
     * 使用常量时间比对校验内部运维摘要接口请求头 {@code x-ops-bridge-key}。
     *
     * @param providedKey 请求头传入的密钥值
     * @return 密钥已配置且匹配时返回 {@code true}，否则返回 {@code false}
     */
    public boolean isOpsBridgeAuthorized(String providedKey) {
        String expected = trimToEmpty(bridgeSecret);
        String actual = trimToEmpty(providedKey);
        if (expected.isEmpty() || actual.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 查询指定日期（默认北京时间当日）的天问体育真实业务汇总数据，供 Pulse 21:00 晚报拉取。
     *
     * @param dayInput 目标日期字符串（格式 {@code YYYY-MM-DD}），为空或非法时回退当日
     * @return 符合跨项目运维摘要契约的只读 JSON Map
     */
    public Map<String, Object> buildOpsSummary(String dayInput) {
        String day = normalizeDay(dayInput);
        long newUsersToday = queryLongSafe(
                "SELECT COUNT(1) FROM tw_h5_user WHERE DATE(created_at) = ?", 0L, day);
        long paidOrdersToday = queryLongSafe(
                "SELECT COUNT(1) FROM tw_h5_pay_order WHERE status = 'PAID' "
                        + "AND DATE(COALESCE(paid_at, updated_at, created_at)) = ?",
                0L,
                day);
        BigDecimal paidUsd = queryDecimalSafe(
                "SELECT COALESCE(SUM(COALESCE(NULLIF(CAST(actual_amount AS DECIMAL(18,4)), 0), usd_amount, 0)), 0) "
                        + "FROM tw_h5_pay_order WHERE status = 'PAID' "
                        + "AND DATE(COALESCE(paid_at, updated_at, created_at)) = ?",
                BigDecimal.ZERO,
                day);
        long pendingWithdraws = queryLongSafe(
                "SELECT COUNT(1) FROM tw_h5_withdraw_order WHERE status = 'PENDING_AUDIT'", 0L);
        long pendingPayOrders = queryLongSafe(
                "SELECT COUNT(1) FROM tw_h5_pay_order WHERE status = 'PENDING'", 0L);
        long totalUsers = queryLongSafe("SELECT COUNT(1) FROM tw_h5_user", 0L);

        String paidAmountSummary = "$" + paidUsd.setScale(2, RoundingMode.HALF_UP).toPlainString() + " USDT";
        Map<String, Object> predToday = queryDailyHitSummaryMap(day);

        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("pendingWithdraws", pendingWithdraws);
        extra.put("pendingPayOrders", pendingPayOrders);
        extra.put("totalUsers", totalUsers);
        extra.put("predictionToday", predToday);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("project", "tianwen-ai");
        out.put("day", day);
        out.put("newUsersToday", newUsersToday);
        out.put("paidOrdersToday", paidOrdersToday);
        out.put("paidAmountSummary", paidAmountSummary);
        out.put("pendingCount", pendingWithdraws);
        out.put("predictionToday", predToday);
        out.put("extra", extra);
        return out;
    }

    /**
     * 每日中午 12:20（北京时间）自动汇总昨日全天及今日实时预测率并推送私密运营频道。
     */
    @Scheduled(cron = "0 20 12 * * ?", zone = "Asia/Shanghai")
    public void pushNoonDailyHitRateReport() {
        LocalDate today = LocalDate.now(SHANGHAI_ZONE);
        String yesterday = today.minusDays(1L).toString();
        String todayStr = today.toString();
        Map<String, Object> ySum = queryDailyHitSummaryMap(yesterday);
        Map<String, Object> tSum = queryDailyHitSummaryMap(todayStr);
        long ySettled = toLongVal(ySum.get("settled"));
        if (ySettled <= 0 && toLongVal(tSum.get("settled")) <= 0) {
            return;
        }
        String banner = "昨日(" + yesterday + ") 全站预测率 " + ySum.get("hitRateText")
                + "（" + ySum.get("hit") + "/" + ySettled + "）";
        List<String> lines = new ArrayList<>();
        lines.add("• <b>昨日全站主推：</b><code>" + ySum.get("hitRateText") + "</code>（"
                + ySum.get("hit") + "中 / " + ySettled + "场，净胜率 " + ySum.get("netRateText") + "）");
        lines.add("• <b>昨日精选 90+：</b><code>" + ySum.get("high90HitRateText") + "</code>（"
                + ySum.get("high90Hit") + "中 / " + ySum.get("high90Settled") + "场）");
        lines.add("• <b>昨日足球 / 篮球：</b>足球 <code>" + ySum.get("footballHitRateText")
                + "</code> ｜ 篮球 <code>" + ySum.get("basketballHitRateText") + "</code>");
        lines.add("");
        lines.add("• <b>今日实时进度（" + todayStr + "）：</b><code>" + tSum.get("hitRateText")
                + "</code>（" + tSum.get("hit") + "中 / " + tSum.get("settled") + "场）");
        lines.add("• <b>汇报时间：</b><code>" + nowBeijing() + "</code>（北京时间）");
        sendOpsAlertSync(
                "📊 【天问体育｜每日预测率日报】",
                banner,
                lines,
                "tianwen:daily-hit-report:noon:" + todayStr,
                43200);
    }

    /**
     * 每日 23:30（北京时间）推送当日预测率阶段汇总日报（当日已结算满 5 场时触发）。
     */
    @Scheduled(cron = "0 30 23 * * ?", zone = "Asia/Shanghai")
    public void pushNightDailyHitRateReport() {
        String todayStr = LocalDate.now(SHANGHAI_ZONE).toString();
        Map<String, Object> tSum = queryDailyHitSummaryMap(todayStr);
        long settled = toLongVal(tSum.get("settled"));
        if (settled < 5) {
            return;
        }
        String banner = "今日(" + todayStr + ") 已结算 " + settled + " 场 · 总预测率 " + tSum.get("hitRateText");
        List<String> lines = List.of(
                "• <b>当日全站主推：</b><code>" + tSum.get("hitRateText") + "</code>（"
                        + tSum.get("hit") + "中 / " + settled + "场，净胜率 " + tSum.get("netRateText") + "）",
                "• <b>当日精选 90+：</b><code>" + tSum.get("high90HitRateText") + "</code>（"
                        + tSum.get("high90Hit") + "中 / " + tSum.get("high90Settled") + "场）",
                "• <b>足球 / 篮球分项：</b>足球 <code>" + tSum.get("footballHitRateText")
                        + "</code> ｜ 篮球 <code>" + tSum.get("basketballHitRateText") + "</code>",
                "",
                "• <b>汇报时间：</b><code>" + nowBeijing() + "</code>（北京时间）");
        sendOpsAlertSync(
                "📈 【天问体育｜晚间预测率汇总】",
                banner,
                lines,
                "tianwen:daily-hit-report:night:" + todayStr,
                43200);
    }

    private Map<String, Object> queryDailyHitSummaryMap(String day) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("day", day);
        out.put("settled", 0L);
        out.put("hit", 0L);
        out.put("high90Settled", 0L);
        out.put("high90Hit", 0L);
        out.put("hitRateText", "-");
        out.put("netRateText", "-");
        out.put("high90HitRateText", "-");
        out.put("footballHitRateText", "-");
        out.put("basketballHitRateText", "-");
        if (jdbcTemplate == null) {
            return out;
        }
        try {
            String sql = "SELECT "
                    + "SUM(CASE WHEN result_status IN (1,2,3,4,5) THEN 1 ELSE 0 END) AS settled, "
                    + "SUM(CASE WHEN result_status IN (1,3,4) THEN 1 ELSE 0 END) AS hit, "
                    + "ROUND(100.0 * SUM(CASE WHEN result_status IN (1,3,4) THEN 1 ELSE 0 END) "
                    + "/ NULLIF(SUM(CASE WHEN result_status IN (1,2,3,4,5) THEN 1 ELSE 0 END), 0), 1) AS hit_rate, "
                    + "ROUND(100.0 * SUM(CASE WHEN result_status IN (1,4) THEN 1 ELSE 0 END) "
                    + "/ NULLIF(SUM(CASE WHEN result_status IN (1,2,4,5) THEN 1 ELSE 0 END), 0), 1) AS net_rate, "
                    + "SUM(CASE WHEN rate >= 90 AND result_status IN (1,2,3,4,5) THEN 1 ELSE 0 END) AS h90_settled, "
                    + "SUM(CASE WHEN rate >= 90 AND result_status IN (1,3,4) THEN 1 ELSE 0 END) AS h90_hit, "
                    + "ROUND(100.0 * SUM(CASE WHEN rate >= 90 AND result_status IN (1,3,4) THEN 1 ELSE 0 END) "
                    + "/ NULLIF(SUM(CASE WHEN rate >= 90 AND result_status IN (1,2,3,4,5) THEN 1 ELSE 0 END), 0), 1) AS h90_rate, "
                    + "ROUND(100.0 * SUM(CASE WHEN (sport IS NULL OR sport = '' OR sport = 'football') "
                    + "AND (market IS NULL OR market NOT IN ('让分','大小分')) AND result_status IN (1,3,4) THEN 1 ELSE 0 END) "
                    + "/ NULLIF(SUM(CASE WHEN (sport IS NULL OR sport = '' OR sport = 'football') "
                    + "AND (market IS NULL OR market NOT IN ('让分','大小分')) AND result_status IN (1,2,3,4,5) THEN 1 ELSE 0 END), 0), 1) AS fb_rate, "
                    + "ROUND(100.0 * SUM(CASE WHEN (sport = 'basketball' OR market IN ('让分','大小分','胜负')) "
                    + "AND result_status IN (1,3,4) THEN 1 ELSE 0 END) "
                    + "/ NULLIF(SUM(CASE WHEN (sport = 'basketball' OR market IN ('让分','大小分','胜负')) "
                    + "AND result_status IN (1,2,3,4,5) THEN 1 ELSE 0 END), 0), 1) AS bk_rate "
                    + "FROM football_ai_recommend_record "
                    + "WHERE is_latest = 1 AND result_status != 9 AND (recommend_role = 'primary' OR recommend_role IS NULL) "
                    + "AND DATE(match_time) = ?";
            Map<String, Object> row = jdbcTemplate.queryForMap(sql, day);
            if (row != null) {
                out.put("settled", toLongVal(row.get("settled")));
                out.put("hit", toLongVal(row.get("hit")));
                out.put("high90Settled", toLongVal(row.get("h90_settled")));
                out.put("high90Hit", toLongVal(row.get("h90_hit")));
                out.put("hitRateText", formatPctText(row.get("hit_rate")));
                out.put("netRateText", formatPctText(row.get("net_rate")));
                out.put("high90HitRateText", formatPctText(row.get("h90_rate")));
                out.put("footballHitRateText", formatPctText(row.get("fb_rate")));
                out.put("basketballHitRateText", formatPctText(row.get("bk_rate")));
            }
        } catch (Exception e) {
            log.debug("每日预测率汇总查询忽略异常: {}", e.getMessage());
        }
        return out;
    }

    private static long toLongVal(Object val) {
        if (val instanceof Number n) {
            return n.longValue();
        }
        try {
            return val == null ? 0L : Long.parseLong(String.valueOf(val).trim());
        } catch (Exception e) {
            return 0L;
        }
    }

    private static String formatPctText(Object val) {
        if (val == null) {
            return "-";
        }
        try {
            return String.format(Locale.US, "%.1f%%", Double.parseDouble(String.valueOf(val)));
        } catch (Exception e) {
            return "-";
        }
    }

    /**
     * 清洗用户手机号、邮箱或账号标识，在私有运维 Telegram 通知中直接返回完整去空格文本。
     *
     * @param raw 原始手机号、邮箱或账号字符串
     * @return 清洗后的展示文本；为空时返回「匿名用户」
     */
    public static String maskAccount(String raw) {
        String s = trimToEmpty(raw);
        if (s.isEmpty()) {
            return "匿名用户";
        }
        return s;
    }

    /**
     * 对链上收款或提现钱包地址进行首尾截断脱敏，严禁输出完整地址。
     *
     * @param address 原始链上地址
     * @return 首 4 尾 4 脱敏格式
     */
    public static String maskAddress(String address) {
        String s = trimToEmpty(address);
        if (s.isEmpty()) {
            return "-";
        }
        if (s.length() <= 10) {
            return s.substring(0, Math.min(2, s.length())) + "***" + s.substring(Math.max(0, s.length() - 2));
        }
        return s.substring(0, 4) + "..." + s.substring(s.length() - 4);
    }

    /**
     * 当收到新的后台管理员注册申请时异步推送中文待审批提醒；测试或占位邮箱静默跳过。
     *
     * @param username    申请登录账号
     * @param email       申请联系邮箱
     * @param displayName 申请人显示姓名
     * @param applyNote   申请说明备注
     * @param clientIp    申请人来源 IP
     */
    public void notifyAdminRegisterApply(
            String username,
            String email,
            String displayName,
            String applyNote,
            String clientIp) {
        if (isAdminApplyTestEmail(email) || isAdminApplyTestEmail(username)) {
            return;
        }
        String safeUser = nonEmptyOrDefault(username, "-");
        String safeEmail = nonEmptyOrDefault(email, "未填写");
        String safeName = nonEmptyOrDefault(displayName, safeUser);
        String safeNote = nonEmptyOrDefault(applyNote, "未填写申请说明");
        String safeIp = nonEmptyOrDefault(clientIp, "未知");
        List<String> lines = new ArrayList<>();
        lines.add("申请账号：" + htmlEsc(safeUser));
        lines.add("显示姓名：" + htmlEsc(safeName));
        lines.add("联系邮箱：" + htmlEsc(safeEmail));
        lines.add("申请说明：" + htmlEsc(safeNote));
        lines.add("来源 IP：" + htmlEsc(safeIp));
        lines.add("审批入口：" + htmlEsc(adminUrl));
        dispatchAfterCommit(
                "天问后台｜新管理员注册待审批",
                "收到新的后台账号申请，请前往「账号与审批」核验开通或驳回",
                lines,
                "admin-register-apply:" + safeUser.toLowerCase(Locale.ROOT),
                60);
    }

    /**
     * 判断后台注册申请邮箱或账号是否属于测试占位地址，命中时静默跳过 Telegram 提醒。
     *
     * @param raw 邮箱或账号文本
     * @return 命中测试邮箱特征返回 {@code true}
     */
    static boolean isAdminApplyTestEmail(String raw) {
        String value = trimToEmpty(raw).toLowerCase(Locale.ROOT);
        if (value.isEmpty()) {
            return false;
        }
        if (isInternalSmokeAccount(value)) {
            return true;
        }
        if (value.startsWith("qa.")
                || value.startsWith("smoke.")
                || value.startsWith("probe.")
                || value.startsWith("e2e.")
                || value.startsWith("autotest.")) {
            return true;
        }
        int atIdx = value.lastIndexOf('@');
        if (atIdx > 0 && atIdx < value.length() - 1) {
            String local = value.substring(0, atIdx);
            String domain = value.substring(atIdx + 1).replaceAll("\\.+$", "");
            if (local.startsWith("qa.")
                    || local.startsWith("smoke.")
                    || local.startsWith("probe.")
                    || local.startsWith("e2e.")
                    || local.startsWith("autotest.")) {
                return true;
            }
            if ("mailinator.com".equals(domain)
                    || domain.startsWith("example.")
                    || domain.endsWith(".example.com")
                    || domain.endsWith(".example.org")
                    || domain.endsWith(".example.net")
                    || domain.endsWith(".test")
                    || domain.endsWith(".invalid")
                    || domain.endsWith(".local")) {
                return true;
            }
        }
        return false;
    }

    /**
     * 将通知任务挂接到当前事务提交后异步执行；若当前无活跃事务则直接异步投递。
     */
    private void dispatchAfterCommit(
            String title,
            String banner,
            List<String> lines,
            String alertKey,
            int cooldownSeconds) {
        dispatchAfterCommit(title, banner, lines, alertKey, cooldownSeconds, null);
    }

    private void dispatchAfterCommit(
            String title,
            String banner,
            List<String> lines,
            String alertKey,
            int cooldownSeconds,
            Map<String, Object> visitorContext) {
        if (!isDispatchConfigured()) {
            return;
        }
        Runnable task = () -> asyncExecutor.execute(
                () -> sendOpsAlertSync(title, banner, lines, alertKey, cooldownSeconds, visitorContext));
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    /**
     * 执行单次留白卡片同步发送（含内存有界冷却去重校验），供异步任务与单元测试调用。
     *
     * @param title 卡片标题（含项目标签）
     * @param banner 引用摘要横幅
     * @param lines 正文行列表
     * @param alertKey 冷却/去重键
     * @param cooldownSeconds 冷却秒数
     * @return 实际发出返回 {@code true}，被冷却抑制或未配置/失败返回 {@code false}
     */
    boolean sendOpsAlertSync(
            String title,
            String banner,
            List<String> lines,
            String alertKey,
            int cooldownSeconds) {
        return sendOpsAlertSync(title, banner, lines, alertKey, cooldownSeconds, null);
    }

    boolean sendOpsAlertSync(
            String title,
            String banner,
            List<String> lines,
            String alertKey,
            int cooldownSeconds,
            Map<String, Object> visitorContext) {
        if (!isDispatchConfigured()) {
            return false;
        }
        if (!acquireCooldown(alertKey, cooldownSeconds)) {
            return false;
        }
        try {
            if (!bridgeUrl.isEmpty() && !bridgeSecret.isEmpty()) {
                return postToOpsBridge(title, banner, lines, alertKey, cooldownSeconds, visitorContext);
            }
            if (!botToken.isEmpty() && !chatId.isEmpty()) {
                return postDirectTelegram(title, banner, lines);
            }
            return false;
        } catch (Exception e) {
            log.warn("发送天问运营 Telegram 通知异常: title={}, reason={}", title, e.getMessage());
            return false;
        }
    }

    private boolean postToOpsBridge(
            String title,
            String banner,
            List<String> lines,
            String alertKey,
            int cooldownSeconds,
            Map<String, Object> visitorContext) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        body.put("banner", banner);
        body.put("lines", lines);
        body.put("buttonText", "🔎 打开后台查看");
        body.put("buttonUrl", adminUrl);
        if (!trimToEmpty(alertKey).isEmpty()) {
            body.put("alertKey", alertKey.trim());
        }
        if (cooldownSeconds > 0) {
            body.put("cooldownSeconds", cooldownSeconds);
        }
        if (visitorContext != null && !visitorContext.isEmpty()) {
            body.put("visitorContext", visitorContext);
        }

        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(trimSlash(bridgeUrl) + "/api/v1/portal/ops-alert"))
                .timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json")
                .header("x-ops-bridge-key", bridgeSecret)
                .POST(HttpRequest.BodyPublishers.ofString(JSON.toJSONString(body), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            log.warn("Ops Bridge 推送返回异常状态: status={}, title={}", resp.statusCode(), title);
            return false;
        }
        return true;
    }

    private boolean postDirectTelegram(String title, String banner, List<String> lines) throws Exception {
        String htmlText = formatWhitespaceCardHtml(title, banner, lines);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("chat_id", chatId);
        payload.put("text", htmlText);
        payload.put("parse_mode", "HTML");
        payload.put("disable_web_page_preview", Boolean.TRUE);
        if (!adminUrl.isEmpty()) {
            Map<String, Object> btn = new LinkedHashMap<>();
            btn.put("text", "🔎 打开后台查看");
            btn.put("url", adminUrl);
            payload.put("reply_markup", Map.of("inline_keyboard", List.of(List.of(btn))));
        }

        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("https://api.telegram.org/bot" + botToken + "/sendMessage"))
                .timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.toJSONString(payload), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            log.warn("Telegram Bot API 推送返回异常状态: status={}, title={}", resp.statusCode(), title);
            return false;
        }
        return true;
    }

    /**
     * 将天问体育运营标题统一转换为「可爱清爽风」（5 色轻重圆点 + 场景小图标 + ✦/✿ 标点）。
     *
     * @param rawTitle 原始标题
     * @return 规范后的可爱清爽风标题
     */
    private static String stylizeCuteTitle(String rawTitle) {
        String t = trimToEmpty(rawTitle);
        if (t.isEmpty()) {
            return "🔵 ⚽ ✦ 天问体育 · 运营通知 ✦";
        }
        if (t.startsWith("🔴") || t.startsWith("🟠") || t.startsWith("🟡") || t.startsWith("🟢") || t.startsWith("🔵")) {
            return t;
        }
        String core = t.replaceFirst("^[\\p{So}\\p{Sk}\\uFE0F\\u200D\\s]+", "")
                .replace("【", "")
                .replace("】", "")
                .replace("｜", " · ")
                .replace("|", " · ")
                .trim();
        if (core.contains("异常") || core.contains("失败") || core.contains("告警")) {
            return "🔴 🛠️ ✦ " + core + " ✦";
        }
        if (core.contains("提现") || core.contains("待审") || core.contains("咨询")) {
            return "🟠 💸 ✦ " + core + " ✦";
        }
        if (core.contains("到账") || core.contains("履约") || core.contains("开通")) {
            return "🟢 🎉 ✿ " + core + " ✿";
        }
        String icon = core.contains("注册") ? "🌱" : core.contains("日报") || core.contains("汇总") ? "🌙" : core.contains("互动") ? "💬" : "⚽";
        return "🔵 " + icon + " ✦ " + core + " ✦";
    }

    /**
     * 将单调的黑点正文条目升级为精致语义小图标。
     *
     * @param entry 原始条目文本
     * @return 升级后的条目文本
     */
    private static String stylizeCuteLine(String entry) {
        if (entry == null || !entry.startsWith("• ")) {
            return entry == null ? "" : entry;
        }
        String rest = entry.substring(2);
        if (rest.contains("金额") || rest.contains("实付") || rest.contains("实收") || rest.contains("余额")) return "💵 " + rest;
        if (rest.contains("通道") || rest.contains("支付") || rest.contains("币种") || rest.contains("公链")) return "💳 " + rest;
        if (rest.contains("套餐") || rest.contains("商品") || rest.contains("方案")) return "🎁 " + rest;
        if (rest.contains("用户") || rest.contains("账号") || rest.contains("昵称") || rest.contains("会员")) return "👤 " + rest;
        if (rest.contains("地区") || rest.contains("国家") || rest.contains("设备")) return "🌍 " + rest;
        if (rest.contains("来源") || rest.contains("渠道")) return "🔗 " + rest;
        if (rest.contains("单号") || rest.contains("订单")) return "🧾 " + rest;
        if (rest.contains("命中") || rest.contains("预测") || rest.contains("胜率")) return "🎯 " + rest;
        if (rest.contains("内容") || rest.contains("评论") || rest.contains("动态")) return "💬 " + rest;
        return "▫️ " + rest;
    }

    /**
     * 按全生态统一「可爱清爽风」卡片规范构造 Telegram HTML 文本。
     *
     * @param title 卡片标题（含表情与【天问体育】标签）
     * @param banner 引用摘要横幅文案
     * @param lines 正文行列表（空字符串分段，自动提取或追加北京时间落款）
     * @return 符合 Telegram HTML parse_mode 的卡片全文
     */
    static String formatWhitespaceCardHtml(String title, String banner, List<String> lines) {
        String styledTitle = stylizeCuteTitle(title);
        String header = "<b>" + htmlEsc(styledTitle) + "</b>";
        String divider = styledTitle.startsWith("🟢") ? "┄┄┄┄ ♡ ┄┄┄┄" : "┄┄┄┄ ✦ ┄┄┄┄";
        String cleanBanner = trimToEmpty(banner).replaceFirst("^[📌✨💡]\\s*", "");
        String bannerIcon = (styledTitle.startsWith("🔴") || styledTitle.startsWith("🟠") || styledTitle.startsWith("🟡")) ? "💡" : "✨";
        String bannerBlock = cleanBanner.isEmpty()
                ? ""
                : "<blockquote><b>" + bannerIcon + " " + htmlEsc(cleanBanner) + "</b></blockquote>";

        String timeFooter = "";
        List<String> kept = new ArrayList<>();
        if (lines != null) {
            for (String raw : lines) {
                String entry = raw == null ? "" : raw.trim();
                if (entry.isEmpty()) {
                    if (!kept.isEmpty() && !kept.get(kept.size() - 1).isEmpty()) {
                        kept.add("");
                    }
                    continue;
                }
                if (entry.startsWith("•") && (entry.contains("时间：") || entry.contains("日期："))) {
                    int idx = entry.indexOf('：');
                    if (idx >= 0 && idx + 1 < entry.length()) {
                        String val = entry.substring(idx + 1).replace("</b>", "").trim();
                        timeFooter = "🕒 " + val;
                        continue;
                    }
                }
                kept.add(stylizeCuteLine(entry));
            }
        }
        while (!kept.isEmpty() && kept.get(kept.size() - 1).isEmpty()) {
            kept.remove(kept.size() - 1);
        }
        if (timeFooter.isEmpty()) {
            timeFooter = "🕒 <code>" + nowBeijing() + "</code>（北京时间）";
        }

        List<String> sections = new ArrayList<>();
        List<String> cur = new ArrayList<>();
        for (String item : kept) {
            if (item.isEmpty()) {
                if (!cur.isEmpty()) {
                    sections.add(String.join("\n", cur));
                    cur.clear();
                }
            } else {
                cur.add(item);
            }
        }
        if (!cur.isEmpty()) {
            sections.add(String.join("\n", cur));
        }

        List<String> parts = new ArrayList<>();
        parts.add(header);
        if (!bannerBlock.isEmpty()) {
            parts.add(bannerBlock);
        }
        if (!sections.isEmpty()) {
            parts.add(String.join("\n\n" + divider + "\n\n", sections));
        }
        parts.add(timeFooter);
        return String.join("\n\n", parts);
    }

    private boolean isDispatchConfigured() {
        return (!bridgeUrl.isEmpty() && !bridgeSecret.isEmpty())
                || (!botToken.isEmpty() && !chatId.isEmpty());
    }

    private boolean acquireCooldown(String alertKey, int cooldownSeconds) {
        String key = trimToEmpty(alertKey);
        if (key.isEmpty() || cooldownSeconds <= 0) {
            return true;
        }
        long now = System.currentTimeMillis();
        Long existing = cooldownMap.get(key);
        if (existing != null && existing > now) {
            return false;
        }
        if (cooldownMap.size() >= MAX_COOLDOWN_ENTRIES) {
            evictExpiredCooldowns(now);
        }
        cooldownMap.put(key, now + cooldownSeconds * 1000L);
        return true;
    }

    private void evictExpiredCooldowns(long now) {
        Iterator<Map.Entry<String, Long>> it = cooldownMap.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Long> e = it.next();
            if (e.getValue() == null || e.getValue() <= now) {
                it.remove();
            }
        }
        if (cooldownMap.size() >= MAX_COOLDOWN_ENTRIES) {
            Iterator<String> keyIt = cooldownMap.keySet().iterator();
            int removed = 0;
            while (keyIt.hasNext() && removed < 256) {
                keyIt.next();
                keyIt.remove();
                removed++;
            }
        }
    }

    private long queryLongSafe(String sql, long fallback, Object... args) {
        if (jdbcTemplate == null) {
            return fallback;
        }
        try {
            Long val = (args == null || args.length == 0)
                    ? jdbcTemplate.queryForObject(sql, Long.class)
                    : jdbcTemplate.queryForObject(sql, Long.class, args);
            return val == null ? fallback : val;
        } catch (Exception e) {
            log.debug("ops-summary 查询忽略异常: {}", e.getMessage());
            return fallback;
        }
    }

    private BigDecimal queryDecimalSafe(String sql, BigDecimal fallback, Object... args) {
        if (jdbcTemplate == null) {
            return fallback;
        }
        try {
            BigDecimal val = jdbcTemplate.queryForObject(sql, BigDecimal.class, args);
            return val == null ? fallback : val;
        } catch (Exception e) {
            log.debug("ops-summary 金额查询忽略异常: {}", e.getMessage());
            return fallback;
        }
    }

    private static String normalizeDay(String raw) {
        String s = trimToEmpty(raw);
        if (ISO_DAY_PATTERN.matcher(s).matches()) {
            try {
                return LocalDate.parse(s).toString();
            } catch (Exception ignored) {
            }
        }
        return LocalDate.now(SHANGHAI_ZONE).toString();
    }

    private static String describeOrderPlan(TianwenPayOrder order) {
        String orderType = trimToEmpty(order.getOrderType()).toLowerCase(Locale.ROOT);
        String planCode = trimToEmpty(order.getPlanCode()).toLowerCase(Locale.ROOT);
        if ("wallet_topup".equals(orderType) || planCode.startsWith("topup_")) {
            return "U钱包储值（" + (planCode.isEmpty() ? "topup" : planCode) + "）";
        }
        if ("svip".equals(planCode)) {
            return "SVIP会员月卡（$41.90）";
        }
        if ("king".equals(planCode) || "supreme".equals(planCode)) {
            return "至尊VIP月卡（$139.00）";
        }
        if ("vip".equals(planCode)) {
            return "VIP会员月卡（$13.90）";
        }
        if ("unlock".equals(orderType) || "unlock".equals(planCode)) {
            String recId = trimToEmpty(order.getRecommendationId());
            return recId.isEmpty() ? "单场AI推荐解锁" : ("单场AI推荐解锁 #" + recId);
        }
        return nonEmptyOrDefault(order.getTitle(), planCode.isEmpty() ? "天问服务订单" : planCode);
    }

    private static String formatAmount(BigDecimal primary, String fallbackText) {
        if (primary != null) {
            BigDecimal clean = primary.stripTrailingZeros();
            if (clean.scale() < 0) {
                clean = clean.setScale(0, RoundingMode.UNNECESSARY);
            }
            return clean.toPlainString();
        }
        String fb = trimToEmpty(fallbackText);
        return fb.isEmpty() ? "0" : fb;
    }

    private static String nowBeijing() {
        return LocalDateTime.now(SHANGHAI_ZONE).format(BJ_TIME_FMT);
    }

    private static String resolveConfig(String configured, String envName) {
        String val = trimToEmpty(configured);
        if (!val.isEmpty()) {
            return val;
        }
        return trimToEmpty(System.getenv(envName));
    }

    private static String resolveFirstCommaToken(String raw) {
        String s = trimToEmpty(raw);
        if (s.isEmpty()) {
            return "";
        }
        int idx = s.indexOf(',');
        return idx >= 0 ? s.substring(0, idx).trim() : s;
    }

    private static String trimSlash(String s) {
        String t = trimToEmpty(s);
        while (t.endsWith("/")) {
            t = t.substring(0, t.length() - 1);
        }
        return t;
    }

    private static String trimToEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    private static String nonEmptyOrDefault(String s, String def) {
        String t = trimToEmpty(s);
        return t.isEmpty() ? def : t;
    }

    private static String htmlEsc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }
}
