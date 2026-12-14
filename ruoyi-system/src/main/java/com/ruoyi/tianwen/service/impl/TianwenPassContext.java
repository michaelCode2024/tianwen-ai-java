package com.ruoyi.tianwen.service.impl;

import java.util.Map;

/**
 * 当前 HTTP 请求周期内的免注册看球通行口令上下文。
 *
 * <p>由 {@code TianwenPassFilter} 在请求入口校验 {@code X-Tianwen-Pass} 后写入，
 * 并在 {@code finally} 块中强制清理，供权限策略服务与推荐列表服务无侵入读取。
 */
public final class TianwenPassContext {

    private static final ThreadLocal<Map<String, Object>> HOLDER = new ThreadLocal<>();

    private TianwenPassContext() {}

    /**
     * 绑定当前请求已通过校验的通行口令信息。
     *
     * @param passInfo 有效口令详情（包含 passCode、planCode、expireAt 等）
     */
    public static void set(Map<String, Object> passInfo) {
        if (passInfo == null || !Boolean.TRUE.equals(passInfo.get("valid"))) {
            HOLDER.remove();
            return;
        }
        HOLDER.set(passInfo);
    }

    /**
     * 获取当前请求绑定的有效通行口令详情。
     *
     * @return 口令信息 Map，未携带或无效时返回 {@code null}
     */
    public static Map<String, Object> get() {
        return HOLDER.get();
    }

    /**
     * 判断当前请求是否持有有效且未过期的看球通行口令。
     *
     * @return 有效返回 {@code true}，否则返回 {@code false}
     */
    public static boolean hasValidPass() {
        Map<String, Object> info = HOLDER.get();
        return info != null && Boolean.TRUE.equals(info.get("valid"));
    }

    /**
     * 清理当前线程上下文，防止容器线程池复用导致串号。
     */
    public static void clear() {
        HOLDER.remove();
    }
}
