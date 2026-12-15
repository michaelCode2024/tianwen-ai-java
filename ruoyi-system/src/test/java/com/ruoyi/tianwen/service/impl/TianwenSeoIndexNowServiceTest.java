package com.ruoyi.tianwen.service.impl;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TianwenSeoIndexNowServiceTest {

    @Test
    void buildUpcomingUrlsIncludesHubsAndAllSixLanguages() {
        TianwenSeoIndexNowService service = new TianwenSeoIndexNowService();
        List<String> urls = service.buildUpcomingUrls(List.of("10086"));

        assertTrue(urls.contains("https://sports.kitspry.com/predictions/"));
        assertTrue(urls.contains("https://sports.kitspry.com/zh/predictions/"));
        assertTrue(urls.contains("https://sports.kitspry.com/predictions/track-record/"));
        assertTrue(urls.contains("https://sports.kitspry.com/match/10086/"));
        assertTrue(urls.contains("https://sports.kitspry.com/zh/match/10086/"));
        assertTrue(urls.contains("https://sports.kitspry.com/es/match/10086/"));
        assertTrue(urls.contains("https://sports.kitspry.com/ja/match/10086/"));
        assertTrue(urls.contains("https://sports.kitspry.com/ko/match/10086/"));
        assertTrue(urls.contains("https://sports.kitspry.com/pt/match/10086/"));
    }

    @Test
    void submitUrlsSkipsWhenKeyMissing() {
        TianwenSeoIndexNowService service = new TianwenSeoIndexNowService();
        Map<String, Object> result = service.submitUrls(List.of("https://sports.kitspry.com/match/10086/"));
        assertEquals(false, result.get("pushed"));
        assertEquals("missing_key", result.get("reason"));
    }
}
