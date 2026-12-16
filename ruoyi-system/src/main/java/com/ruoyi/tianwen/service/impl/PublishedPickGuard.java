package com.ruoyi.tianwen.service.impl;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.mapper.TianwenUnlockMapper;

/** 防止下单或消耗解锁次数时使用临时编号、未发布候选或已失效的推荐。 */
final class PublishedPickGuard {
    private PublishedPickGuard() {}

    static void requirePublished(TianwenUnlockMapper mapper, String id) {
        if (id == null || !id.matches("[1-9][0-9]{0,18}")) {
            throw new ServiceException("recommendationId格式错误");
        }
        long value;
        try {
            value = Long.parseLong(id);
        } catch (NumberFormatException overflow) {
            throw new ServiceException("recommendationId格式错误");
        }
        if (!mapper.isPublished(value)) {
            throw new ServiceException("推荐未发布或已失效");
        }
    }
}
