package com.ruoyi.tianwen.util;

import static org.junit.jupiter.api.Assertions.*;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@link TianwenSportsDict} 单元测试：验证球类队名消歧、生僻队名零中文兜底、
 * 玩法方向翻译、语义化对阵 Slug 编解码及冷门赛事防收录过滤规则。
 */
class TianwenSportsDictTest {

  /** 验证 NBA 与足球同名球队按球类消歧，并核对欧冠俱乐部词典映射。 */
  @Test
  void translatesNbaAndFootballDisambiguation() {
    assertEquals("Boston Celtics", TianwenSportsDict.translateTeam("凯尔特人", true));
    assertEquals("Celtic", TianwenSportsDict.translateTeam("凯尔特人", false));
    assertEquals("Golden State Warriors", TianwenSportsDict.translateTeam("勇士", true));
    assertEquals("Sabah FC", TianwenSportsDict.translateTeam("萨巴赫", false));
    assertEquals("Barcelona", TianwenSportsDict.translateTeam("巴塞罗那", false));
  }

  /** 验证未收录的冷门球队与联赛名在兜底音译后不包含任何中文字符。 */
  @Test
  void guaranteesZeroCjkOnUnknownTeamsAndLeagues() {
    String unknownTeam = TianwenSportsDict.translateTeam("奇特未知联", false);
    String unknownLeague = TianwenSportsDict.translateLeague("神秘甲级联赛");
    assertFalse(TianwenSportsDict.containsCjk(unknownTeam));
    assertFalse(TianwenSportsDict.containsCjk(unknownLeague));
    assertFalse(unknownTeam.isBlank());
    assertFalse(unknownLeague.isBlank());
  }

  /** 验证方向翻译、语义化 Slug 生成以及旧纯数字/合成 ID 提取逻辑。 */
  @Test
  void translatesDirectionsAndBuildsSeoSlug() {
    assertEquals("Under (2.5)", TianwenSportsDict.translateDirection("小球", "2.5", true));
    assertEquals("Home Win", TianwenSportsDict.translateDirection("主胜", "", true));
    assertEquals(
        "sabah-fc-vs-barcelona-86520",
        TianwenSportsDict.buildMatchSeoSlug("Sabah FC", "Barcelona", "86520"));
    assertEquals("86520", TianwenSportsDict.extractRecIdFromSlug("sabah-fc-vs-barcelona-86520"));
    assertEquals("86520", TianwenSportsDict.extractRecIdFromSlug("86520"));
    assertEquals(
        "pm_jiebao_12345",
        TianwenSportsDict.extractRecIdFromSlug("arsenal-vs-chelsea-pm_jiebao_12345"));
  }

  /** 验证主流职业联赛放行收录，青年赛、大学赛及低级别冷门联赛被过滤。 */
  @Test
  void filtersNonIndexableMinorAndYouthFixtures() {
    Map<String, Object> major = new LinkedHashMap<>();
    major.put("league_name", "英超");
    major.put("home_team", "阿森纳");
    major.put("guest_team", "切尔西");
    assertTrue(TianwenSportsDict.isIndexableFixture(major));

    Map<String, Object> youth = new LinkedHashMap<>();
    youth.put("league_name", "日大学锦");
    youth.put("home_team", "仙台大学");
    youth.put("guest_team", "关西大学");
    assertFalse(TianwenSportsDict.isIndexableFixture(youth));

    Map<String, Object> minor = new LinkedHashMap<>();
    minor.put("league_name", "印展联U21");
    minor.put("home_team", "亚当斯联合SA U21");
    minor.put("guest_team", "比达纳加尔U21");
    assertFalse(TianwenSportsDict.isIndexableFixture(minor));
  }
}
