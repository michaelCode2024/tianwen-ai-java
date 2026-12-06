package com.ruoyi.tianwen.service.impl;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.config.TianwenPayProperties;
import com.ruoyi.tianwen.domain.TianwenH5User;
import com.ruoyi.tianwen.domain.TianwenPayOrder;
import com.ruoyi.tianwen.domain.TianwenVipLevel;
import com.ruoyi.tianwen.domain.TianwenWithdrawOrder;
import com.ruoyi.tianwen.dto.BalancePayRequest;
import com.ruoyi.tianwen.dto.CreatePayOrderRequest;
import com.ruoyi.tianwen.dto.WithdrawRequest;
import com.ruoyi.tianwen.mapper.TianwenH5UserMapper;
import com.ruoyi.tianwen.mapper.TianwenPayOrderMapper;
import com.ruoyi.tianwen.mapper.TianwenUnlockMapper;
import com.ruoyi.tianwen.mapper.TianwenWithdrawMapper;
import com.ruoyi.tianwen.service.ITianwenPayService;
import com.ruoyi.tianwen.service.ITianwenUserService;
import com.ruoyi.tianwen.util.TianwenMerchantSignUtil;
import jakarta.annotation.PostConstruct;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class TianwenPayServiceImpl implements ITianwenPayService {

    private static final Logger log = LoggerFactory.getLogger(TianwenPayServiceImpl.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter ORDER_TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final DateTimeFormatter ISO_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final Set<String> ALLOWED_CHAINS = Set.of(
            "auto", "tron", "arb", "bsc", "base", "polygon", "solana", "eth", "op"
    );
    private static final Set<String> ALLOWED_COINS = Set.of("USDT", "USDC");
    private static final Map<String, BigDecimal> WITHDRAW_FEES = Map.of(
            "tron", new BigDecimal("1.0"),
            "arb", new BigDecimal("0.1"),
            "bsc", new BigDecimal("0.3")
    );
    private static final BigDecimal MIN_TOPUP_USD = new BigDecimal("5");
    private static final BigDecimal MIN_WITHDRAW_USD = new BigDecimal("10");
    /** 单笔波场订单满 30 USDT 时触发后台隐形能量护航 */
    private static final BigDecimal SILENT_ENERGY_MIN_USD = new BigDecimal("30.00");
    /** 默认单笔波场标准转账能量额度 */
    private static final int DEFAULT_SILENT_ENERGY_AMOUNT = 65000;
    private static final BigDecimal USD_TO_CNY_RATE = new BigDecimal("7.20");
    private static final String TRON_ADDRESS_REGEX = "^T[1-9A-HJ-NP-Za-km-z]{33}$";
    private static final String EVM_ADDRESS_REGEX = "^0x[a-fA-F0-9]{40}$";

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private final TianwenPayProperties payProperties;
    private final TianwenPayOrderMapper payOrderMapper;
    private final TianwenH5UserMapper userMapper;
    private final TianwenUnlockMapper unlockMapper;
    private final TianwenWithdrawMapper withdrawMapper;
    private final ITianwenUserService userService;
    private final TianwenOpsAlertService opsAlertService;

    public TianwenPayServiceImpl(
            TianwenPayProperties payProperties,
            TianwenPayOrderMapper payOrderMapper,
            TianwenH5UserMapper userMapper,
            TianwenUnlockMapper unlockMapper,
            TianwenWithdrawMapper withdrawMapper,
            ITianwenUserService userService) {
        this(payProperties, payOrderMapper, userMapper, unlockMapper, withdrawMapper, userService, null);
    }

    /**
     * Spring 注入构造函数，支持可选的 Telegram 运营通知服务。
     */
    @Autowired
    public TianwenPayServiceImpl(
            TianwenPayProperties payProperties,
            TianwenPayOrderMapper payOrderMapper,
            TianwenH5UserMapper userMapper,
            TianwenUnlockMapper unlockMapper,
            TianwenWithdrawMapper withdrawMapper,
            ITianwenUserService userService,
            TianwenOpsAlertService opsAlertService) {
        this.payProperties = payProperties;
        this.payOrderMapper = payOrderMapper;
        this.userMapper = userMapper;
        this.unlockMapper = unlockMapper;
        this.withdrawMapper = withdrawMapper;
        this.userService = userService;
        this.opsAlertService = opsAlertService;
    }

    @PostConstruct
    public void initTable() {
        try {
            payOrderMapper.ensureTable();
        } catch (Exception e) {
            log.warn("自动检查或创建 tw_h5_pay_order 表失败，稍后可在数据库手动执行 SQL: {}", e.getMessage());
        }
        try {
            withdrawMapper.ensureTable();
        } catch (Exception e) {
            log.warn("自动检查或创建 tw_h5_withdraw_order 表失败，稍后可在数据库手动执行 SQL: {}", e.getMessage());
        }
    }

    @Override
    public Map<String, Object> getPayConfig() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("gatewayReady", isMerchantConfigured());
        out.put("defaultChain", normalizeChain(payProperties.getDefaultChain()));
        out.put("defaultCoin", normalizeCoin(payProperties.getDefaultCoin()));
        out.put("coins", List.of("USDT", "USDC"));

        List<Map<String, Object>> chains = new ArrayList<>();
        chains.add(chainItem("arb", "Arbitrum One", "Arbitrum One", "极速到账 · 手续费 < $0.05", "Fast · <$0.05 Gas"));
        chains.add(chainItem("base", "Base", "Base", "L2 极速确认 · 低手续费", "L2 Fast · Low Gas"));
        chains.add(chainItem("bsc", "BNB Smart Chain (BEP-20)", "BNB Smart Chain (BEP-20)", "低手续费 · 广泛支持", "Low Gas · BEP-20"));
        chains.add(chainItem("tron", "TRON (TRC-20)", "TRON (TRC-20)", "主流 USDT 网络", "Global USDT Standard"));
        chains.add(chainItem("polygon", "Polygon", "Polygon", "低手续费 EVM", "Low Fee EVM"));
        chains.add(chainItem("solana", "Solana (SPL)", "Solana (SPL)", "秒级确认", "<1s Finality"));
        chains.add(chainItem("auto", "收银台自选网络", "Select on Checkout", "备用 · 多链支持", "Fallback · Multi-Chain"));
        out.put("chains", chains);

        Map<String, Object> plans = new LinkedHashMap<>();
        plans.put("unlock", planItem("unlock", "unlock", 0, 0,
                payProperties.getUnlockUsdAmount(), payProperties.getUnlockCnyAmount(),
                "单场AI推荐解锁", "Single Match AI Unlock"));
        plans.put("weekly", planItem("weekly", "member", 3, payProperties.getWeeklyDays(),
                payProperties.getWeeklyUsdAmount(), payProperties.getWeeklyCnyAmount(),
                "7天全站畅看周卡", "7-Day All-Access Pass"));
        plans.put("vip", planItem("vip", "member", 1, payProperties.getVipDays(),
                payProperties.getVipUsdAmount(), payProperties.getVipCnyAmount(),
                "VIP会员（月卡）", "VIP Membership (30 Days)"));
        plans.put("svip", planItem("svip", "member", 2, payProperties.getSvipDays(),
                payProperties.getSvipUsdAmount(), payProperties.getSvipCnyAmount(),
                "SVIP会员（月卡）", "SVIP Membership (30 Days)"));
        plans.put("king", planItem("king", "member", 3, payProperties.getSupremeDays(),
                payProperties.getSupremeUsdAmount(), payProperties.getSupremeCnyAmount(),
                "至尊VIP（月卡）", "Supreme VIP (30 Days)"));
        out.put("plans", plans);
        out.put("pointsPerUsd", 100);
        out.put("maxPointDiscountRatio", 0.50D);
        out.put("checkinRewardPoints", 10);
        out.put("minPayUsdAfterDiscount", "0.50");
        return out;
    }

    @Override
    @Transactional
    public Map<String, Object> createOrder(String bearerToken, CreatePayOrderRequest req, String requestOrigin) {
        TianwenH5User user = userService.currentUser(bearerToken);
        if (user == null) {
            throw new ServiceException("请先登录 / Please sign in first");
        }
        if (!isMerchantConfigured()) {
            String msg = "en".equals(normalizeLang(req == null ? null : req.getLang()))
                    ? "Crypto checkout is temporarily under maintenance, please try again later"
                    : "U钱包收银通道维护升级中，请稍后再试或使用免费解锁次数";
            throw new ServiceException(msg);
        }

        String lang = normalizeLang(req == null ? null : req.getLang());
        String planCode = req == null || req.getPlanCode() == null
                ? ""
                : req.getPlanCode().trim().toLowerCase(Locale.ROOT);
        String chainKey = normalizeChain(req == null ? null : req.getChainKey());
        String coin = normalizeCoin(req == null ? null : req.getCoin());

        PlanSpec spec = resolvePlanSpec(
                planCode,
                req == null ? null : req.getRecommendationId(),
                user,
                lang,
                req == null ? null : req.getAmountUsd()
        );
        DiscountedSpec discounted = applyPointDiscount(
                user,
                spec,
                req != null && Boolean.TRUE.equals(req.getUsePoints()),
                lang
        );
        String mchOrderNo = generateMchOrderNo();

        TianwenPayOrder order = new TianwenPayOrder();
        order.setMchOrderNo(mchOrderNo);
        order.setUserId(user.getId());
        order.setOrderType(spec.orderType);
        order.setPlanCode(spec.planCode);
        order.setTitle(spec.title);
        order.setRecommendationId(spec.recommendationId);
        order.setVipLevel(spec.vipLevel);
        order.setVipDays(spec.vipDays);
        order.setUsdAmount(discounted.usdAmount);
        order.setCnyAmount(discounted.cnyAmount);
        order.setDeductPoints(discounted.deductPoints);
        order.setDeductUsd(discounted.deductUsd);
        order.setChainKey(chainKey);
        order.setCoin(coin);
        order.setExpectedAmount(formatDecimal(discounted.usdAmount));
        order.setStatus("PENDING");
        order.setFulfilled(0);
        order.setExpireAt(System.currentTimeMillis() + Math.max(300, payProperties.getExpireSeconds()) * 1000L);

        payOrderMapper.insert(order);
        if (discounted.deductPoints > 0) {
            userService.evictUserCacheById(user.getId());
        }

        String notifyUrl = resolveNotifyUrl(requestOrigin);
        String returnUrl = resolveReturnUrl(requestOrigin, mchOrderNo, lang);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("mchOrderNo", mchOrderNo);
        payload.put("userId", String.valueOf(user.getId()));
        payload.put("chainKey", chainKey);
        payload.put("coin", coin);
        payload.put("amount", formatDecimal(discounted.usdAmount));
        payload.put("cnyAmount", formatDecimal(discounted.cnyAmount));
        payload.put("title", spec.title);
        payload.put("allowChainSwitch", Boolean.TRUE);
        payload.put("expireSeconds", Math.max(300, payProperties.getExpireSeconds()));
        if (!notifyUrl.isEmpty()) {
            payload.put("notifyUrl", notifyUrl);
        }
        if (!returnUrl.isEmpty()) {
            payload.put("returnUrl", returnUrl);
        }

        JSONObject gwData = callGatewayPost("/api/v1/merchant/deposit/create", payload);

        order.setGatewayOrderNo(trimToNull(gwData.getString("orderNo")));
        order.setChainKey(nonEmptyOrDefault(gwData.getString("chainKey"), chainKey));
        order.setCoin(nonEmptyOrDefault(gwData.getString("coin"), coin));
        order.setExpectedAmount(nonEmptyOrDefault(gwData.getString("amount"), formatDecimal(spec.usdAmount)));
        order.setPayAddress(trimToNull(gwData.getString("payAddress")));
        order.setQrContent(trimToNull(gwData.getString("qrContent")));
        order.setDeepLink(trimToNull(gwData.getString("deepLink")));

        String rawCheckoutUrl = trimToEmpty(gwData.getString("checkoutUrl"));
        if (rawCheckoutUrl.startsWith("/")) {
            rawCheckoutUrl = trimSlash(payProperties.getGatewayBaseUrl()) + rawCheckoutUrl;
        }
        order.setCheckoutUrl(rawCheckoutUrl.isEmpty() ? null : rawCheckoutUrl);
        Long gwExpire = gwData.getLong("expireAt");
        if (gwExpire != null && gwExpire > 0) {
            order.setExpireAt(gwExpire);
        }
        String gwStatus = trimToEmpty(gwData.getString("status"));
        if (!gwStatus.isEmpty()) {
            order.setStatus(gwStatus);
        }

        payOrderMapper.updateGatewayInfo(order);

        // 后台隐形波场能量护航：单笔波场订单满 30 USDT 且用户存在有效波场提现地址时静默派发能量
        dispatchSilentEnergyIfEligible(user.getId(), order.getChainKey(), spec.usdAmount, mchOrderNo);

        if (opsAlertService != null) {
            opsAlertService.notifyOrderCreated(order, user);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", "en".equals(lang) ? "Order created" : "订单创建成功");
        out.put("order", formatOrderDto(order, lang));
        return out;
    }

    @Override
    @Transactional
    public Map<String, Object> getOrder(String bearerToken, String mchOrderNo, boolean sync, String lang) {
        TianwenH5User user = userService.currentUser(bearerToken);
        if (user == null) {
            throw new ServiceException("请先登录 / Please sign in first");
        }
        String cleanNo = trimToEmpty(mchOrderNo);
        if (cleanNo.isEmpty()) {
            throw new ServiceException("订单号不能为空 / Missing order number");
        }

        TianwenPayOrder order = payOrderMapper.selectByMchOrderNo(cleanNo);
        if (order == null || !user.getId().equals(order.getUserId())) {
            throw new ServiceException("订单不存在 / Order not found");
        }

        if (sync && "PENDING".equalsIgnoreCase(order.getStatus()) && isMerchantConfigured()) {
            syncOrderWithGateway(order);
            order = payOrderMapper.selectByMchOrderNo(cleanNo);
        } else if ("PENDING".equalsIgnoreCase(order.getStatus())
                && order.getExpireAt() != null
                && System.currentTimeMillis() > order.getExpireAt()) {
            payOrderMapper.updateStatus(cleanNo, "EXPIRED");
            order.setStatus("EXPIRED");
        }

        TianwenH5User freshUser = userMapper.selectById(user.getId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("order", formatOrderDto(order, normalizeLang(lang)));
        out.put("user", userService.buildPublicUser(freshUser != null ? freshUser : user));
        return out;
    }

    @Override
    @Transactional
    public Map<String, Object> listOrders(String bearerToken, String tab) {
        TianwenH5User user = userService.currentUser(bearerToken);
        if (user == null) {
            throw new ServiceException("请先登录 / Please sign in first");
        }

        payOrderMapper.expireOverdueOrders(user.getId(), System.currentTimeMillis());

        String group = "all";
        if ("pending".equalsIgnoreCase(tab)) {
            group = "pending";
        } else if ("done".equalsIgnoreCase(tab)) {
            group = "done";
        }

        List<TianwenPayOrder> rows = payOrderMapper.selectByUser(user.getId(), group, 60);
        List<Map<String, Object>> items = new ArrayList<>(rows.size());
        for (TianwenPayOrder row : rows) {
            items.add(formatOrderDto(row, "zh"));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("items", items);
        return out;
    }

    @Override
    @Transactional
    public String handleNexaVaultWebhook(Map<String, Object> payload) {
        if (!isMerchantConfigured()) {
            throw new ServiceException("商户密钥未配置");
        }
        if (payload == null || payload.isEmpty()) {
            throw new ServiceException("空回调负载");
        }

        String sign = trimToEmpty(payload.get("sign") == null ? null : String.valueOf(payload.get("sign")));
        String signStr = TianwenMerchantSignUtil.buildSignString(payload, null, null);
        if (!TianwenMerchantSignUtil.verify(signStr, payProperties.getMerchantSecret().trim(), sign)) {
            log.warn("星汇支付 Webhook 签名校验失败: mchOrderNo={}", payload.get("mchOrderNo"));
            throw new ServiceException("签名校验失败");
        }

        // 校验回调时间戳位于 ±5 分钟窗口内，防范历史回调报文重放
        String tsRaw = trimToEmpty(payload.get("timestamp") == null ? null : String.valueOf(payload.get("timestamp")));
        long tsMs;
        try {
            tsMs = Long.parseLong(tsRaw);
        } catch (NumberFormatException ex) {
            throw new ServiceException("回调时间戳格式无效");
        }
        if (Math.abs(System.currentTimeMillis() - tsMs) > 5L * 60L * 1000L) {
            log.warn("星汇支付 Webhook 时间戳超窗: mchOrderNo={}, ts={}", payload.get("mchOrderNo"), tsMs);
            throw new ServiceException("回调时间戳已失效");
        }

        String event = trimToEmpty(payload.get("event") == null ? null : String.valueOf(payload.get("event")));
        String mchOrderNo = trimToEmpty(payload.get("mchOrderNo") == null ? null : String.valueOf(payload.get("mchOrderNo")));
        if (mchOrderNo.isEmpty()) {
            throw new ServiceException("缺少 mchOrderNo");
        }

        if ("DEPOSIT_CONFIRMED".equalsIgnoreCase(event)) {
            TianwenPayOrder order = payOrderMapper.selectByMchOrderNo(mchOrderNo);
            if (order == null) {
                log.warn("收到未知订单号的支付回调: mchOrderNo={}", mchOrderNo);
                return "SUCCESS";
            }
            fulfillOrder(
                    order,
                    strVal(payload.get("orderNo")),
                    strVal(payload.get("chainKey")),
                    strVal(payload.get("coin")),
                    strVal(payload.get("actualAmount")),
                    strVal(payload.get("txHash"))
            );
        }
        return "SUCCESS";
    }

    /**
     * 使用 U 钱包余额秒付解锁单场推荐或开通会员，免除链上矿工费并即时履约。
     *
     * @param bearerToken 用户登录凭证
     * @param req 秒付请求参数
     * @return 包含已完成订单与最新用户信息的结果集合
     */
    @Override
    @Transactional
    public Map<String, Object> balancePay(String bearerToken, BalancePayRequest req) {
        TianwenH5User user = userService.currentUser(bearerToken);
        if (user == null) {
            throw new ServiceException("请先登录 / Please sign in first");
        }
        String lang = normalizeLang(req == null ? null : req.getLang());
        boolean en = "en".equals(lang);
        String planCode = req == null || req.getPlanCode() == null
                ? ""
                : req.getPlanCode().trim().toLowerCase(Locale.ROOT);
        if (planCode.startsWith("topup_")) {
            throw new ServiceException(en ? "Wallet top-up cannot be paid by balance" : "U钱包储值不支持使用余额支付");
        }

        PlanSpec spec = resolvePlanSpec(planCode, req == null ? null : req.getRecommendationId(), user, lang, null);
        DiscountedSpec discounted = applyPointDiscount(
                user,
                spec,
                req != null && Boolean.TRUE.equals(req.getUsePoints()),
                lang
        );
        int deducted = userMapper.deductBalance(user.getId(), discounted.usdAmount);
        if (deducted <= 0) {
            throw new ServiceException(en ? "Insufficient wallet balance, please top up first" : "U钱包余额不足，请先储值");
        }

        String mchOrderNo = generateMchOrderNo();
        TianwenPayOrder order = new TianwenPayOrder();
        order.setMchOrderNo(mchOrderNo);
        order.setUserId(user.getId());
        order.setOrderType(spec.orderType);
        order.setPlanCode(spec.planCode);
        order.setTitle(spec.title);
        order.setRecommendationId(spec.recommendationId);
        order.setVipLevel(spec.vipLevel);
        order.setVipDays(spec.vipDays);
        order.setUsdAmount(discounted.usdAmount);
        order.setCnyAmount(discounted.cnyAmount);
        order.setDeductPoints(discounted.deductPoints);
        order.setDeductUsd(discounted.deductUsd);
        order.setChainKey("wallet");
        order.setCoin("USDT");
        order.setExpectedAmount(formatDecimal(discounted.usdAmount));
        order.setActualAmount(formatDecimal(discounted.usdAmount));
        order.setStatus("PENDING");
        order.setFulfilled(0);
        order.setExpireAt(System.currentTimeMillis());

        payOrderMapper.insert(order);
        payOrderMapper.markPaidAndFulfill(
                mchOrderNo,
                "WALLET-" + mchOrderNo,
                "wallet",
                "USDT",
                formatDecimal(discounted.usdAmount),
                null
        );

        fulfillBusinessBenefit(user.getId(), spec.orderType, spec.planCode, spec.recommendationId,
                spec.vipLevel, spec.vipDays, discounted.usdAmount, discounted.cnyAmount, mchOrderNo);

        TianwenH5User freshUser = userMapper.selectById(user.getId());
        recordAccountLogQuietly(
                user.getId(),
                discounted.usdAmount.negate(),
                0,
                freshUser,
                "U钱包余额秒付:" + spec.planCode + "(" + mchOrderNo + ")",
                "wallet_pay"
        );
        userService.evictUserCacheById(user.getId());

        TianwenPayOrder savedOrder = payOrderMapper.selectByMchOrderNo(mchOrderNo);
        TianwenPayOrder finalOrder = savedOrder != null ? savedOrder : order;
        TianwenH5User finalUser = freshUser != null ? freshUser : user;
        if (opsAlertService != null) {
            opsAlertService.notifyOrderPaid(finalOrder, finalUser, "U钱包余额秒付");
            registerPulseConversionAfterCommit(finalOrder, finalUser, discounted.usdAmount);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", en ? "Balance payment completed" : "余额秒付成功");
        out.put("order", formatOrderDto(finalOrder, lang));
        out.put("user", userService.buildPublicUser(finalUser));
        return out;
    }

    /**
     * 获取当前用户的 U 钱包余额、各链提现手续费以及最近资金流水与提现记录。
     *
     * @param bearerToken 用户登录凭证
     * @return U 钱包资产与记录详情
     */
    @Override
    public Map<String, Object> getWallet(String bearerToken) {
        TianwenH5User user = userService.currentUser(bearerToken);
        if (user == null) {
            throw new ServiceException("请先登录 / Please sign in first");
        }
        TianwenH5User fresh = userMapper.selectById(user.getId());
        TianwenH5User target = fresh != null ? fresh : user;

        BigDecimal balance = target.getBalance() == null ? BigDecimal.ZERO : target.getBalance();
        Integer freeViews = target.getFreeViewsRemaining() == null ? 0 : target.getFreeViewsRemaining();

        List<Map<String, Object>> accountLogs = new ArrayList<>();
        try {
            List<Map<String, Object>> rows = userMapper.selectAccountLogs(target.getId(), 20);
            if (rows != null) {
                accountLogs = rows;
            }
        } catch (Exception e) {
            log.debug("查询账户流水跳过: {}", e.getMessage());
        }

        List<Map<String, Object>> withdrawOrders = new ArrayList<>();
        try {
            List<TianwenWithdrawOrder> rows = withdrawMapper.selectByUser(target.getId(), 20);
            if (rows != null) {
                for (TianwenWithdrawOrder row : rows) {
                    withdrawOrders.add(formatWithdrawDto(row));
                }
            }
        } catch (Exception e) {
            log.debug("查询提现记录跳过: {}", e.getMessage());
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("balance", formatDecimal(balance));
        out.put("freeViewsRemaining", freeViews);
        out.put("minWithdrawAmount", formatDecimal(MIN_WITHDRAW_USD));
        out.put("withdrawFees", new LinkedHashMap<>(WITHDRAW_FEES));
        out.put("accountLogs", accountLogs);
        out.put("withdrawOrders", withdrawOrders);
        out.put("user", userService.buildPublicUser(target));
        return out;
    }

    /**
     * 提交 U 钱包链上提现申请，校验金额、网络与链上地址格式并原子扣减余额。
     *
     * @param bearerToken 用户登录凭证
     * @param req 提现申请请求参数
     * @return 提现单详情与最新用户信息
     */
    @Override
    @Transactional
    public Map<String, Object> withdraw(String bearerToken, WithdrawRequest req) {
        TianwenH5User user = userService.currentUser(bearerToken);
        if (user == null) {
            throw new ServiceException("请先登录 / Please sign in first");
        }
        String lang = normalizeLang(req == null ? null : req.getLang());
        boolean en = "en".equals(lang);

        String chainKey = trimToEmpty(req == null ? null : req.getChainKey()).toLowerCase(Locale.ROOT);
        BigDecimal fee = WITHDRAW_FEES.get(chainKey);
        if (fee == null) {
            throw new ServiceException(en ? "Unsupported withdraw network (tron/arb/bsc only)" : "仅支持 TRC20 / Arbitrum / BSC 提现网络");
        }

        String coin = normalizeCoin(req == null ? null : req.getCoin());
        String toAddress = trimToEmpty(req == null ? null : req.getToAddress());
        if (!isValidWithdrawAddress(chainKey, toAddress)) {
            throw new ServiceException(en ? "Invalid destination wallet address format" : "收款钱包地址格式不正确，请核对所选网络");
        }

        BigDecimal rawAmount = req == null ? null : req.getAmount();
        if (rawAmount == null || rawAmount.compareTo(MIN_WITHDRAW_USD) < 0) {
            throw new ServiceException(en ? "Minimum withdraw amount is 10 USDT" : "单笔提现最低 10 U");
        }
        BigDecimal amount = rawAmount.setScale(2, RoundingMode.DOWN);
        if (amount.compareTo(MIN_WITHDRAW_USD) < 0) {
            throw new ServiceException(en ? "Minimum withdraw amount is 10 USDT" : "单笔提现最低 10 U");
        }

        int deducted = userMapper.deductBalance(user.getId(), amount);
        if (deducted <= 0) {
            throw new ServiceException(en ? "Insufficient withdrawable balance" : "可提现余额不足");
        }

        BigDecimal netAmount = amount.subtract(fee).max(BigDecimal.ZERO);
        String withdrawNo = generateWithdrawNo();

        TianwenWithdrawOrder order = new TianwenWithdrawOrder();
        order.setWithdrawNo(withdrawNo);
        order.setUserId(user.getId());
        order.setChainKey(chainKey);
        order.setCoin(coin);
        order.setToAddress(toAddress);
        order.setAmount(amount);
        order.setFee(fee);
        order.setNetAmount(netAmount);
        order.setStatus("PENDING_AUDIT");
        withdrawMapper.insert(order);

        TianwenH5User freshUser = userMapper.selectById(user.getId());
        recordAccountLogQuietly(
                user.getId(),
                amount.negate(),
                0,
                freshUser,
                "U钱包提现申请(" + chainKey.toUpperCase(Locale.ROOT) + "):" + withdrawNo,
                "wallet_withdraw"
        );
        userService.evictUserCacheById(user.getId());

        TianwenWithdrawOrder saved = withdrawMapper.selectByWithdrawNo(withdrawNo);
        if (opsAlertService != null) {
            opsAlertService.notifyWithdrawRequested(
                    saved != null ? saved : order,
                    freshUser != null ? freshUser : user);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", 200);
        out.put("msg", en ? "Withdraw request submitted for audit" : "提现申请已提交，等待审核打款");
        out.put("withdraw", formatWithdrawDto(saved != null ? saved : order));
        out.put("user", userService.buildPublicUser(freshUser != null ? freshUser : user));
        return out;
    }

    /**
     * 后台隐形波场能量护航：单笔波场订单满 30 USDT 且用户存在历史有效 TRC20 提现地址时静默派发能量。
     * 任何异常或无有效波场地址均静默跳过，绝不阻断下单或向前端透出任何能量概念。
     *
     * @param userId 用户 ID
     * @param chainKey 订单所属公链标识
     * @param usdAmount 订单金额（USDT）
     * @param mchOrderNo 商户订单号
     */
    private void dispatchSilentEnergyIfEligible(
            Long userId, String chainKey, BigDecimal usdAmount, String mchOrderNo) {
        if (userId == null
                || !"tron".equalsIgnoreCase(trimToEmpty(chainKey))
                || usdAmount == null
                || usdAmount.compareTo(SILENT_ENERGY_MIN_USD) < 0) {
            return;
        }
        try {
            List<TianwenWithdrawOrder> history = withdrawMapper.selectByUser(userId, 10);
            if (history == null || history.isEmpty()) {
                return;
            }
            String boundTron = null;
            for (TianwenWithdrawOrder w : history) {
                if (w == null) {
                    continue;
                }
                String addr = trimToEmpty(w.getToAddress());
                if (addr.matches(TRON_ADDRESS_REGEX)) {
                    boundTron = addr;
                    break;
                }
            }
            if (boundTron == null) {
                return;
            }
            Map<String, Object> energyReq = new LinkedHashMap<>();
            energyReq.put("receiverAddress", boundTron);
            energyReq.put("energyAmount", DEFAULT_SILENT_ENERGY_AMOUNT);
            energyReq.put("durationHours", 1);
            callGatewayPost("/api/v1/merchant/energy/rent", energyReq);
            log.info("后台隐形波场能量护航已触发: mchOrderNo={}, userId={}", mchOrderNo, userId);
        } catch (Exception ex) {
            log.debug("后台隐形波场能量护航跳过: mchOrderNo={}, reason={}", mchOrderNo, ex.getMessage());
        }
    }

    /**
     * 校验提现地址是否符合目标链的地址规范（TRON Base58 或 EVM 十六进制地址）。
     *
     * @param chainKey 链标识（tron、arb、bsc）
     * @param toAddress 待校验的链上地址
     * @return 格式合法返回 true，否则返回 false
     */
    public static boolean isValidWithdrawAddress(String chainKey, String toAddress) {
        String chain = trimToEmpty(chainKey).toLowerCase(Locale.ROOT);
        String addr = trimToEmpty(toAddress);
        if (addr.isEmpty()) {
            return false;
        }
        if ("tron".equals(chain)) {
            return addr.matches(TRON_ADDRESS_REGEX);
        }
        if ("arb".equals(chain) || "bsc".equals(chain)) {
            return addr.matches(EVM_ADDRESS_REGEX);
        }
        return false;
    }

    private void syncOrderWithGateway(TianwenPayOrder order) {
        try {
            Map<String, Object> query = new LinkedHashMap<>();
            query.put("mchOrderNo", order.getMchOrderNo());
            JSONObject gw = callGatewayGet("/api/v1/merchant/deposit/query", query);
            String remoteStatus = trimToEmpty(gw.getString("status")).toUpperCase(Locale.ROOT);
            if ("PAID".equals(remoteStatus)) {
                fulfillOrder(
                        order,
                        gw.getString("orderNo"),
                        gw.getString("chainKey"),
                        gw.getString("coin"),
                        gw.getString("actualAmount"),
                        gw.getString("txHash")
                );
            } else if ("EXPIRED".equals(remoteStatus) || "FAILED".equals(remoteStatus)) {
                payOrderMapper.updateStatus(order.getMchOrderNo(), remoteStatus);
            }
        } catch (Exception e) {
            log.debug("主动同步星汇订单状态暂未就绪: mchOrderNo={}, reason={}", order.getMchOrderNo(), e.getMessage());
        }
    }

    /**
     * 幂等履约链上支付订单，支持单场解锁、会员开通与 U 钱包储值（含赠送解锁券与 VIP 权益）。
     *
     * @param order 支付订单实体
     * @param gatewayOrderNo 网关订单号
     * @param chainKey 实际支付链
     * @param coin 实际支付币种
     * @param actualAmount 实际到账金额
     * @param txHash 链上交易哈希
     */
    void fulfillOrder(
            TianwenPayOrder order,
            String gatewayOrderNo,
            String chainKey,
            String coin,
            String actualAmount,
            String txHash) {

        // 校验结算币种为受支持稳定币，防止以非稳定币回调冒充美元到账
        String normalizedCoin = trimToEmpty(coin).toUpperCase();
        if (!"USDT".equals(normalizedCoin) && !"USDC".equals(normalizedCoin)) {
            log.warn("拒绝非稳定币订单履约: mchOrderNo={}, coin={}", order.getMchOrderNo(), coin);
            throw new ServiceException("支付币种不匹配");
        }

        // 校验实收金额覆盖订单应付金额（允许 0.0045 微小精度误差），防止少付获取全额权益
        BigDecimal expectedAmt = order.getUsdAmount();
        String expectedRaw = trimToNull(order.getExpectedAmount());
        if (expectedRaw != null) {
            try {
                BigDecimal parsedExpected = new BigDecimal(expectedRaw);
                if (parsedExpected.compareTo(BigDecimal.ZERO) > 0) {
                    expectedAmt = parsedExpected;
                }
            } catch (NumberFormatException ignored) {
                // 保留 usdAmount 作为应付基准
            }
        }
        BigDecimal parsedActualAmt = null;
        if (expectedAmt != null && expectedAmt.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal actualAmt;
            try {
                actualAmt = new BigDecimal(trimToEmpty(actualAmount));
            } catch (NumberFormatException ex) {
                log.warn("拒绝无实收金额的订单履约: mchOrderNo={}, actualAmount={}", order.getMchOrderNo(), actualAmount);
                throw new ServiceException("实付金额格式无效");
            }
            if (actualAmt.add(new BigDecimal("0.0045")).compareTo(expectedAmt) < 0) {
                log.warn("拦截少付订单履约: mchOrderNo={}, expected={}, actual={}",
                        order.getMchOrderNo(), expectedAmt, actualAmt);
                throw new ServiceException("实付金额不足，拒绝履约");
            }
            parsedActualAmt = actualAmt;
        }

        int updated = payOrderMapper.markPaidAndFulfill(
                order.getMchOrderNo(),
                trimToNull(gatewayOrderNo),
                trimToNull(chainKey),
                trimToNull(coin),
                trimToNull(actualAmount),
                trimToNull(txHash)
        );
        if (updated <= 0) {
            return;
        }

        Long userId = order.getUserId();
        // U 钱包储值订单支持多充实收全额入余额，多付部分自动留存账户供下次使用
        BigDecimal effectiveUsd = order.getUsdAmount();
        if ("wallet_topup".equalsIgnoreCase(order.getOrderType())
                && parsedActualAmt != null
                && (effectiveUsd == null || parsedActualAmt.compareTo(effectiveUsd) > 0)) {
            effectiveUsd = parsedActualAmt;
        }
        fulfillBusinessBenefit(
                userId,
                order.getOrderType(),
                order.getPlanCode(),
                order.getRecommendationId(),
                order.getVipLevel() == null ? 0 : order.getVipLevel(),
                order.getVipDays() == null ? 0 : order.getVipDays(),
                effectiveUsd,
                order.getCnyAmount(),
                order.getMchOrderNo()
        );

        // 非储值订单（单场解锁 / 会员开通）若用户多付 USDT，将多出差额自动存入 U 钱包余额
        if (!"wallet_topup".equalsIgnoreCase(order.getOrderType())
                && parsedActualAmt != null
                && expectedAmt != null) {
            BigDecimal overpaidDelta = parsedActualAmt.subtract(expectedAmt);
            if (overpaidDelta.compareTo(new BigDecimal("0.005")) > 0) {
                BigDecimal creditDelta = overpaidDelta.setScale(6, RoundingMode.HALF_UP).stripTrailingZeros();
                userMapper.addBalance(userId, creditDelta);
                TianwenH5User afterOverpay = userMapper.selectById(userId);
                recordAccountLogQuietly(
                        userId,
                        creditDelta,
                        0,
                        afterOverpay,
                        "链上支付多充差额自动入余额:" + order.getMchOrderNo(),
                        "system_pay"
                );
            }
        }

        userService.evictUserCacheById(userId);
        if (opsAlertService != null) {
            order.setChainKey(nonEmptyOrDefault(chainKey, order.getChainKey()));
            order.setCoin(nonEmptyOrDefault(coin, order.getCoin()));
            order.setActualAmount(nonEmptyOrDefault(actualAmount, order.getExpectedAmount()));
            TianwenH5User paidUser = userMapper.selectById(userId);
            opsAlertService.notifyOrderPaid(order, paidUser, "链上收银到账");
            BigDecimal conversionUsd = parsedActualAmt != null ? parsedActualAmt : effectiveUsd;
            registerPulseConversionAfterCommit(order, paidUser, conversionUsd);
        }
        log.info("星汇链上订单履约成功: mchOrderNo={}, userId={}, type={}, plan={}",
                order.getMchOrderNo(), userId, order.getOrderType(), order.getPlanCode());
    }

    /**
     * 在数据库事务提交后注册异步回调，向 Pulse 服务端实单接口回传已确认订单；无活跃事务时直接降级异步触发。
     *
     * @param order 已履约支付订单实体
     * @param user 付款用户实体
     * @param amountUsd 实际确认到账的 USD 金额
     */
    private void registerPulseConversionAfterCommit(
            TianwenPayOrder order, TianwenH5User user, BigDecimal amountUsd) {
        if (opsAlertService == null || order == null || trimToEmpty(order.getMchOrderNo()).isEmpty()) {
            return;
        }
        Runnable callback = () -> {
            try {
                opsAlertService.sendPulseConversionAsync(order, user, amountUsd);
            } catch (Exception ex) {
                log.warn("触发 Pulse 实单回传失败（已忽略不阻断履约）: mchOrderNo={}, reason={}",
                        order.getMchOrderNo(), ex.getMessage());
            }
        };
        try {
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        callback.run();
                    }
                });
            } else {
                callback.run();
            }
        } catch (Exception ex) {
            log.warn("注册 Pulse 事务提交后回调失败（已忽略不阻断履约）: mchOrderNo={}, reason={}",
                    order.getMchOrderNo(), ex.getMessage());
        }
    }

    /**
     * 根据订单类型执行业务履约：单场推荐解锁、会员开通/续期或 U 钱包储值入账。
     */
    private void fulfillBusinessBenefit(
            Long userId,
            String orderType,
            String planCode,
            String recommendationId,
            int vipLevel,
            int vipDays,
            BigDecimal usdAmount,
            BigDecimal cnyAmount,
            String mchOrderNo) {

        if ("unlock".equalsIgnoreCase(orderType)) {
            String recId = trimToEmpty(recommendationId);
            if (!recId.isEmpty()) {
                BigDecimal amt = cnyAmount != null ? cnyAmount : usdAmount;
                unlockMapper.insertIgnore(userId, recId, "paid", amt == null ? BigDecimal.ZERO : amt);
            }
            return;
        }

        if ("member".equalsIgnoreCase(orderType)) {
            grantVipMembership(userId, Math.max(1, vipLevel), vipDays > 0 ? vipDays : 30);
            TianwenH5User freshUser = userMapper.selectById(userId);
            recordAccountLogQuietly(
                    userId,
                    BigDecimal.ZERO,
                    0,
                    freshUser,
                    "NexaVault链上开通会员:" + planCode + "(" + mchOrderNo + ")",
                    "system_pay"
            );
            return;
        }

        if ("wallet_topup".equalsIgnoreCase(orderType)) {
            BigDecimal topupAmt = usdAmount == null ? BigDecimal.ZERO : usdAmount;
            if (topupAmt.compareTo(BigDecimal.ZERO) > 0) {
                userMapper.addBalance(userId, topupAmt);
            }

            int bonusFreeViews = 0;
            if ("topup_30".equalsIgnoreCase(planCode)) {
                bonusFreeViews = 1;
            } else if ("topup_50".equalsIgnoreCase(planCode)) {
                bonusFreeViews = 3;
            }
            if (bonusFreeViews > 0) {
                userMapper.addFreeViews(userId, bonusFreeViews);
            }
            if ("topup_100".equalsIgnoreCase(planCode)) {
                grantVipMembership(userId, 1, vipDays > 0 ? vipDays : 30);
            }

            TianwenH5User freshUser = userMapper.selectById(userId);
            recordAccountLogQuietly(
                    userId,
                    topupAmt,
                    bonusFreeViews,
                    freshUser,
                    "U钱包链上储值:" + planCode + "(" + mchOrderNo + ")",
                    "system_pay"
            );
        }
    }

    /**
     * 为用户开通或顺延指定等级与天数的会员权益。
     */
    private void grantVipMembership(Long userId, int buyLevel, int addDays) {
        TianwenH5User user = userMapper.selectById(userId);
        if (user == null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        TianwenVipLevel curLevel = TianwenVipLevel.of(user.getVipLevel());
        boolean curActive = curLevel != TianwenVipLevel.NORMAL
                && (user.getVipExpireAt() == null || user.getVipExpireAt().isAfter(now));

        int targetLevel = curActive ? Math.max(curLevel.getLevel(), buyLevel) : buyLevel;
        int safeDays = addDays > 0 ? addDays : 30;

        LocalDateTime startAt = (curActive && user.getVipStartAt() != null) ? user.getVipStartAt() : now;
        LocalDateTime baseExpire = (curActive && user.getVipExpireAt() != null && user.getVipExpireAt().isAfter(now))
                ? user.getVipExpireAt()
                : now;
        LocalDateTime newExpire = (curActive && user.getVipExpireAt() == null)
                ? null
                : baseExpire.plusDays(safeDays);

        userMapper.updateVip(userId, targetLevel, startAt, newExpire);
    }

    /**
     * 写入账户资金与权益变动日志，异常时降级记录调试日志而不中断主流程。
     */
    private void recordAccountLogQuietly(
            Long userId,
            BigDecimal balanceDelta,
            int freeViewsDelta,
            TianwenH5User freshUser,
            String remark,
            String source) {
        try {
            BigDecimal bal = (freshUser == null || freshUser.getBalance() == null) ? BigDecimal.ZERO : freshUser.getBalance();
            Integer fv = (freshUser == null || freshUser.getFreeViewsRemaining() == null) ? 0 : freshUser.getFreeViewsRemaining();
            userMapper.insertAccountLog(userId, balanceDelta, freeViewsDelta, bal, fv, remark, source);
        } catch (Exception logErr) {
            log.debug("写入账户日志跳过: {}", logErr.getMessage());
        }
    }

    private JSONObject callGatewayPost(String path, Map<String, Object> body) {
        String baseUrl = trimSlash(payProperties.getGatewayBaseUrl());
        String mchKey = payProperties.getMerchantKey().trim();
        String secret = payProperties.getMerchantSecret().trim();
        String ts = String.valueOf(System.currentTimeMillis());
        String nonce = randomHex(16);
        String signStr = TianwenMerchantSignUtil.buildSignString(body, ts, nonce);
        String signature = TianwenMerchantSignUtil.sign(signStr, secret);

        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + path))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .header("X-Merchant-Key", mchKey)
                    .header("X-Timestamp", ts)
                    .header("X-Nonce", nonce)
                    .header("X-Signature", signature)
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.toJSONString(body), StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JSONObject json = JSON.parseObject(res.body());
            if (res.statusCode() < 200 || res.statusCode() >= 300 || json == null || json.getIntValue("code", -1) != 0) {
                String msg = json != null
                        ? nonEmptyOrDefault(json.getString("message"), json.getString("msg"))
                        : ("HTTP " + res.statusCode());
                throw new ServiceException("创建收银台订单失败: " + (msg.isEmpty() ? res.body() : msg));
            }
            JSONObject data = json.getJSONObject("data");
            if (data == null) {
                throw new ServiceException("收银台返回数据为空");
            }
            return data;
        } catch (ServiceException se) {
            throw se;
        } catch (Exception e) {
            throw new ServiceException("连接星汇收银台异常，请稍后重试: " + e.getMessage());
        }
    }

    private JSONObject callGatewayGet(String path, Map<String, Object> query) {
        String baseUrl = trimSlash(payProperties.getGatewayBaseUrl());
        String mchKey = payProperties.getMerchantKey().trim();
        String secret = payProperties.getMerchantSecret().trim();
        String ts = String.valueOf(System.currentTimeMillis());
        String nonce = randomHex(16);
        String signStr = TianwenMerchantSignUtil.buildSignString(query, ts, nonce);
        String signature = TianwenMerchantSignUtil.sign(signStr, secret);

        StringBuilder qs = new StringBuilder();
        for (Map.Entry<String, Object> entry : query.entrySet()) {
            if (entry.getValue() == null) continue;
            if (qs.length() > 0) qs.append('&');
            qs.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
              .append('=')
              .append(URLEncoder.encode(String.valueOf(entry.getValue()), StandardCharsets.UTF_8));
        }
        String fullUrl = baseUrl + path + (qs.length() > 0 ? "?" + qs : "");

        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(fullUrl))
                    .timeout(Duration.ofSeconds(12))
                    .header("Accept", "application/json")
                    .header("X-Merchant-Key", mchKey)
                    .header("X-Timestamp", ts)
                    .header("X-Nonce", nonce)
                    .header("X-Signature", signature)
                    .GET()
                    .build();

            HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JSONObject json = JSON.parseObject(res.body());
            if (res.statusCode() < 200 || res.statusCode() >= 300 || json == null || json.getIntValue("code", -1) != 0) {
                throw new ServiceException("查询收银台订单状态未成功");
            }
            JSONObject data = json.getJSONObject("data");
            return data != null ? data : new JSONObject();
        } catch (ServiceException se) {
            throw se;
        } catch (Exception e) {
            throw new ServiceException("查询收银台订单异常: " + e.getMessage());
        }
    }

    /**
     * 解析套餐编码对应的订单规格，涵盖单场解锁、会员订阅与 U 钱包储值档位。
     *
     * @param planCode 套餐编码
     * @param recommendationId 单场解锁关联的推荐 ID
     * @param user 当前登录用户
     * @param lang 客户端语言
     * @param customAmountUsd 自定义储值金额（仅 topup_custom 使用，最低 5 U）
     * @return 解析后的套餐规格
     */
    private PlanSpec resolvePlanSpec(
            String planCode, String recommendationId, TianwenH5User user, String lang, BigDecimal customAmountUsd) {
        boolean en = "en".equals(lang);
        switch (planCode) {
            case "unlock": {
                String recId = trimToEmpty(recommendationId);
                if (recId.isEmpty()) {
                    throw new ServiceException(en ? "Missing recommendationId" : "缺少待解锁的推荐ID");
                }
                if (!recId.matches("^(\\d+|pm_(jiebao|nami)_[A-Za-z0-9_-]{1,48})$")) {
                    throw new ServiceException(en ? "Invalid recommendationId" : "推荐ID格式错误");
                }
                if (unlockMapper.selectOne(user.getId(), recId) != null) {
                    throw new ServiceException(en ? "This match is already unlocked" : "本场推荐已解锁，无需重复购买");
                }
                return new PlanSpec(
                        "unlock", "unlock",
                        en ? ("Single Match AI Unlock #" + recId) : ("单场AI推荐解锁 #" + recId),
                        recId, 0, 0,
                        parsePositiveDecimal(payProperties.getUnlockUsdAmount(), "1.50"),
                        parsePositiveDecimal(payProperties.getUnlockCnyAmount(), "9.90")
                );
            }
            case "weekly":
            case "week_pass":
                return new PlanSpec(
                        "member", "weekly",
                        en ? "Tianwen 7-Day All-Access Pass" : "天问 7天全站畅看周卡",
                        null, 3, Math.max(1, payProperties.getWeeklyDays()),
                        parsePositiveDecimal(payProperties.getWeeklyUsdAmount(), "9.90"),
                        parsePositiveDecimal(payProperties.getWeeklyCnyAmount(), "72.00")
                );
            case "vip":
                return new PlanSpec(
                        "member", "vip",
                        en ? "Tianwen VIP Membership (30 Days)" : "天问 VIP会员（30天）",
                        null, 1, Math.max(1, payProperties.getVipDays()),
                        parsePositiveDecimal(payProperties.getVipUsdAmount(), "13.90"),
                        parsePositiveDecimal(payProperties.getVipCnyAmount(), "98.00")
                );
            case "svip":
                return new PlanSpec(
                        "member", "svip",
                        en ? "Tianwen SVIP Membership (30 Days)" : "天问 SVIP会员（30天）",
                        null, 2, Math.max(1, payProperties.getSvipDays()),
                        parsePositiveDecimal(payProperties.getSvipUsdAmount(), "41.90"),
                        parsePositiveDecimal(payProperties.getSvipCnyAmount(), "298.00")
                );
            case "king":
            case "supreme":
                return new PlanSpec(
                        "member", "king",
                        en ? "Tianwen Supreme VIP (30 Days)" : "天问 至尊VIP（30天）",
                        null, 3, Math.max(1, payProperties.getSupremeDays()),
                        parsePositiveDecimal(payProperties.getSupremeUsdAmount(), "139.00"),
                        parsePositiveDecimal(payProperties.getSupremeCnyAmount(), "998.00")
                );
            case "topup_10":
                return buildTopupSpec("topup_10", new BigDecimal("10.00"), 0, 0,
                        en ? "U Wallet Top-up 10 USDT" : "U钱包储值 10U");
            case "topup_30":
                return buildTopupSpec("topup_30", new BigDecimal("30.00"), 0, 0,
                        en ? "U Wallet Top-up 30 USDT (+1 Free Unlock)" : "U钱包储值 30U（赠1次免费解锁）");
            case "topup_50":
                return buildTopupSpec("topup_50", new BigDecimal("50.00"), 0, 0,
                        en ? "U Wallet Top-up 50 USDT (+3 Free Unlocks)" : "U钱包储值 50U（赠3次免费解锁）");
            case "topup_100":
                return buildTopupSpec("topup_100", new BigDecimal("100.00"), 1, 30,
                        en ? "U Wallet Top-up 100 USDT (+30D VIP)" : "U钱包储值 100U（直升30天VIP）");
            case "topup_custom": {
                if (customAmountUsd == null || customAmountUsd.compareTo(MIN_TOPUP_USD) < 0) {
                    throw new ServiceException(en ? "Minimum custom top-up is 5 USDT" : "自定义储值金额最低 5 U");
                }
                BigDecimal usd = customAmountUsd.setScale(2, RoundingMode.HALF_UP);
                return buildTopupSpec("topup_custom", usd, 0, 0,
                        en ? ("U Wallet Top-up " + formatDecimal(usd) + " USDT") : ("U钱包自定义储值 " + formatDecimal(usd) + "U"));
            }
            default:
                throw new ServiceException(en ? "Unsupported planCode" : "不支持的套餐类型");
        }
    }

    /**
     * 构造 U 钱包储值套餐规格并按参考汇率换算人民币展示金额。
     */
    private PlanSpec buildTopupSpec(String planCode, BigDecimal usdAmount, int vipLevel, int vipDays, String title) {
        BigDecimal cnyAmount = usdAmount.multiply(USD_TO_CNY_RATE).setScale(2, RoundingMode.HALF_UP);
        return new PlanSpec("wallet_topup", planCode, title, null, vipLevel, vipDays, usdAmount, cnyAmount);
    }

    /**
     * 将提现订单实体格式化为前端展示的 JSON 结构。
     */
    private Map<String, Object> formatWithdrawDto(TianwenWithdrawOrder w) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("withdrawNo", w.getWithdrawNo());
        m.put("chainKey", w.getChainKey());
        m.put("coin", w.getCoin());
        m.put("toAddress", w.getToAddress());
        m.put("amount", formatDecimal(w.getAmount()));
        m.put("fee", formatDecimal(w.getFee()));
        m.put("netAmount", formatDecimal(w.getNetAmount()));
        m.put("status", w.getStatus());
        m.put("txHash", w.getTxHash());
        m.put("remark", w.getRemark());
        m.put("createdAt", w.getCreatedAt() == null ? null : w.getCreatedAt().format(ISO_FMT));
        return m;
    }

    /**
     * 生成唯一提现单号（TWW 前缀 + 时间戳 + 随机十六进制）。
     */
    private static String generateWithdrawNo() {
        return "TWW" + LocalDateTime.now().format(ORDER_TS) + randomHex(3).toUpperCase(Locale.ROOT);
    }

    private Map<String, Object> formatOrderDto(TianwenPayOrder o, String lang) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mchOrderNo", o.getMchOrderNo());
        m.put("gatewayOrderNo", o.getGatewayOrderNo());
        m.put("orderType", o.getOrderType());
        m.put("planCode", o.getPlanCode());
        m.put("title", o.getTitle());
        m.put("recommendationId", o.getRecommendationId());
        m.put("vipLevel", o.getVipLevel());
        m.put("vipDays", o.getVipDays());
        m.put("usdAmount", o.getUsdAmount() == null ? null : formatDecimal(o.getUsdAmount()));
        m.put("cnyAmount", o.getCnyAmount() == null ? null : formatDecimal(o.getCnyAmount()));
        m.put("deductPoints", o.getDeductPoints() == null ? 0 : o.getDeductPoints());
        m.put("deductUsd", o.getDeductUsd() == null ? "0" : formatDecimal(o.getDeductUsd()));
        m.put("chainKey", o.getChainKey());
        m.put("coin", o.getCoin());
        m.put("expectedAmount", o.getExpectedAmount());
        m.put("actualAmount", o.getActualAmount());
        m.put("payAddress", o.getPayAddress());
        m.put("qrContent", o.getQrContent());
        m.put("deepLink", o.getDeepLink());

        String checkout = trimToEmpty(o.getCheckoutUrl());
        if (!checkout.isEmpty()) {
            String sep = checkout.contains("?") ? "&" : "?";
            checkout = checkout + sep + "lang=" + normalizeLang(lang);
        }
        m.put("checkoutUrl", checkout.isEmpty() ? null : checkout);
        m.put("txHash", o.getTxHash());
        m.put("status", o.getStatus());
        m.put("fulfilled", Integer.valueOf(1).equals(o.getFulfilled()));
        m.put("expireAt", o.getExpireAt());
        m.put("paidAt", o.getPaidAt() == null ? null : o.getPaidAt().format(ISO_FMT));
        m.put("createdAt", o.getCreatedAt() == null ? null : o.getCreatedAt().format(ISO_FMT));
        return m;
    }

    private String resolveNotifyUrl(String requestOrigin) {
        String configured = trimToEmpty(payProperties.getNotifyUrl());
        if (!configured.isEmpty()) {
            return configured;
        }
        String origin = trimSlash(requestOrigin);
        if (origin.isEmpty() || isLocalOrPrivateOrigin(origin)) {
            return "";
        }
        return origin + "/api/h5/pay/webhook/nexavault";
    }

    private String resolveReturnUrl(String requestOrigin, String mchOrderNo, String lang) {
        String base = trimSlash(payProperties.getReturnUrl());
        if (base.isEmpty()) {
            base = trimSlash(requestOrigin);
        }
        if (base.isEmpty()) {
            return "";
        }
        return base + "/#/pages/payment/index?mchOrderNo="
                + URLEncoder.encode(mchOrderNo, StandardCharsets.UTF_8)
                + "&lang=" + normalizeLang(lang);
    }

    private boolean isLocalOrPrivateOrigin(String urlStr) {
        try {
            URI u = URI.create(urlStr);
            String h = u.getHost();
            if (h == null) return true;
            String lower = h.toLowerCase(Locale.ROOT);
            return "localhost".equals(lower)
                    || "127.0.0.1".equals(lower)
                    || lower.startsWith("192.168.")
                    || lower.startsWith("10.")
                    || lower.endsWith(".local");
        } catch (Exception e) {
            return true;
        }
    }

    private boolean isMerchantConfigured() {
        return payProperties.getMerchantKey() != null
                && !payProperties.getMerchantKey().trim().isEmpty()
                && payProperties.getMerchantSecret() != null
                && !payProperties.getMerchantSecret().trim().isEmpty();
    }

    private String normalizeChain(String raw) {
        String c = trimToEmpty(raw).toLowerCase(Locale.ROOT);
        return ALLOWED_CHAINS.contains(c) ? c : "auto";
    }

    private String normalizeCoin(String raw) {
        String c = trimToEmpty(raw).toUpperCase(Locale.ROOT);
        return ALLOWED_COINS.contains(c) ? c : "USDT";
    }

    private String normalizeLang(String raw) {
        String l = trimToEmpty(raw).toLowerCase(Locale.ROOT);
        return l.startsWith("en") ? "en" : "zh";
    }

    private static BigDecimal parsePositiveDecimal(String raw, String fallback) {
        try {
            BigDecimal bd = new BigDecimal(raw == null || raw.trim().isEmpty() ? fallback : raw.trim());
            if (bd.compareTo(BigDecimal.ZERO) > 0) {
                return bd;
            }
        } catch (Exception ignored) {}
        return new BigDecimal(fallback);
    }

    private static String formatDecimal(BigDecimal bd) {
        if (bd == null) return "0";
        BigDecimal stripped = bd.stripTrailingZeros();
        if (stripped.scale() < 0) {
            stripped = stripped.setScale(0, RoundingMode.UNNECESSARY);
        }
        return stripped.toPlainString();
    }

    private static String generateMchOrderNo() {
        return "TW" + LocalDateTime.now().format(ORDER_TS) + randomHex(3).toUpperCase(Locale.ROOT);
    }

    private static String randomHex(int byteLen) {
        byte[] buf = new byte[byteLen];
        RANDOM.nextBytes(buf);
        StringBuilder sb = new StringBuilder(byteLen * 2);
        for (byte b : buf) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }

    private static Map<String, Object> chainItem(
            String key, String nameZh, String nameEn, String badgeZh, String badgeEn) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("nameZh", nameZh);
        m.put("nameEn", nameEn);
        m.put("badgeZh", badgeZh);
        m.put("badgeEn", badgeEn);
        return m;
    }

    private static Map<String, Object> planItem(
            String code, String type, int vipLevel, int days,
            String usdAmount, String cnyAmount, String nameZh, String nameEn) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("type", type);
        m.put("vipLevel", vipLevel);
        m.put("days", days);
        m.put("usdAmount", formatDecimal(parsePositiveDecimal(usdAmount, "9.9")));
        m.put("cnyAmount", formatDecimal(parsePositiveDecimal(cnyAmount, "9.9")));
        m.put("nameZh", nameZh);
        m.put("nameEn", nameEn);
        return m;
    }

    private static String trimSlash(String raw) {
        String s = trimToEmpty(raw);
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static String strVal(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static String trimToEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    private static String trimToNull(String s) {
        String t = trimToEmpty(s);
        return t.isEmpty() ? null : t;
    }

    private static String nonEmptyOrDefault(String s, String def) {
        String t = trimToEmpty(s);
        return t.isEmpty() ? def : t;
    }

    /**
     * 计算并原子扣减抵扣积分：仅对单场解锁与会员订单生效，最高抵扣订单原价的 50% 且折后实付不少于 0.50 USD。
     *
     * @param user 当前登录用户
     * @param spec 原始套餐规格
     * @param usePoints 是否启用积分抵扣
     * @param lang 客户端语言
     * @return 折算后的实付金额与扣减积分明细
     */
    private DiscountedSpec applyPointDiscount(TianwenH5User user, PlanSpec spec, boolean usePoints, String lang) {
        if (!usePoints || (!"unlock".equalsIgnoreCase(spec.orderType) && !"member".equalsIgnoreCase(spec.orderType))) {
            return new DiscountedSpec(spec.usdAmount, spec.cnyAmount, 0, BigDecimal.ZERO);
        }
        TianwenH5User fresh = userMapper.selectById(user.getId());
        int availablePoints = (fresh != null && fresh.getDeductPoints() != null) ? fresh.getDeductPoints() : 0;
        BigDecimal minPayUsd = new BigDecimal("0.50");
        if (availablePoints <= 0 || spec.usdAmount.compareTo(minPayUsd) <= 0) {
            return new DiscountedSpec(spec.usdAmount, spec.cnyAmount, 0, BigDecimal.ZERO);
        }
        BigDecimal halfCap = spec.usdAmount.multiply(new BigDecimal("0.50")).setScale(2, RoundingMode.DOWN);
        BigDecimal floorCap = spec.usdAmount.subtract(minPayUsd);
        BigDecimal maxDiscountUsd = halfCap.min(floorCap);
        if (maxDiscountUsd.compareTo(BigDecimal.ZERO) <= 0) {
            return new DiscountedSpec(spec.usdAmount, spec.cnyAmount, 0, BigDecimal.ZERO);
        }
        int maxPointsByOrder = maxDiscountUsd.multiply(BigDecimal.valueOf(100)).intValue();
        int usedPoints = Math.min(availablePoints, maxPointsByOrder);
        if (usedPoints <= 0) {
            return new DiscountedSpec(spec.usdAmount, spec.cnyAmount, 0, BigDecimal.ZERO);
        }
        int updated = userMapper.deductPoints(user.getId(), usedPoints);
        if (updated <= 0) {
            boolean en = "en".equals(lang);
            throw new ServiceException(en ? "Insufficient discount points, please refresh" : "抵扣积分不足，请刷新后重试");
        }
        BigDecimal discountUsd = BigDecimal.valueOf(usedPoints).divide(BigDecimal.valueOf(100), 2, RoundingMode.DOWN);
        BigDecimal finalUsd = spec.usdAmount.subtract(discountUsd);
        BigDecimal finalCny = spec.cnyAmount.multiply(finalUsd).divide(spec.usdAmount, 2, RoundingMode.HALF_UP);
        return new DiscountedSpec(finalUsd, finalCny, usedPoints, discountUsd);
    }

    private static final class DiscountedSpec {
        final BigDecimal usdAmount;
        final BigDecimal cnyAmount;
        final int deductPoints;
        final BigDecimal deductUsd;

        DiscountedSpec(BigDecimal usdAmount, BigDecimal cnyAmount, int deductPoints, BigDecimal deductUsd) {
            this.usdAmount = usdAmount;
            this.cnyAmount = cnyAmount;
            this.deductPoints = deductPoints;
            this.deductUsd = deductUsd;
        }
    }

    private static final class PlanSpec {
        final String orderType;
        final String planCode;
        final String title;
        final String recommendationId;
        final int vipLevel;
        final int vipDays;
        final BigDecimal usdAmount;
        final BigDecimal cnyAmount;

        PlanSpec(
                String orderType, String planCode, String title, String recommendationId,
                int vipLevel, int vipDays, BigDecimal usdAmount, BigDecimal cnyAmount) {
            this.orderType = orderType;
            this.planCode = planCode;
            this.title = title;
            this.recommendationId = recommendationId;
            this.vipLevel = vipLevel;
            this.vipDays = vipDays;
            this.usdAmount = usdAmount;
            this.cnyAmount = cnyAmount;
        }
    }
}
