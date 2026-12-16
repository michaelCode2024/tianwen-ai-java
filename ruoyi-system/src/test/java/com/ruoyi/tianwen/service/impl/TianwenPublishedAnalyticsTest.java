package com.ruoyi.tianwen.service.impl;

import static org.junit.jupiter.api.Assertions.*;

import static org.mockito.Mockito.*;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.tianwen.mapper.TianwenUnlockMapper;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

class TianwenPublishedAnalyticsTest {
    static final String NS = "com.ruoyi.tianwen.mapper.TianwenAnalyticsMapper.";

    static Configuration configuration() throws Exception {
        Configuration config = new Configuration();
        // Deliberately resolve cross-namespace includes in application scan order.
        for (String name : List.of("Community", "Analytics", "Recommendation", "Unlock")) {
            String file = "mapper/tianwen/Tianwen" + name + "Mapper.xml";
            try (InputStream stream = TianwenPublishedAnalyticsTest.class.getClassLoader().getResourceAsStream(file)) {
                new XMLMapperBuilder(stream, config, file, config.getSqlFragments()).parse();
            }
        }
        return config;
    }

    static Connection database() throws Exception {
        Connection db = DriverManager.getConnection("jdbc:h2:mem:;MODE=MySQL;DATABASE_TO_LOWER=TRUE");
        db.createStatement().execute("""
            CREATE TABLE football_ai_recommend_record (
              id BIGINT PRIMARY KEY, model VARCHAR(20) DEFAULT 'jiebao', sport VARCHAR(20) DEFAULT 'football',
              match_id VARCHAR(64), home_team VARCHAR(80), guest_team VARCHAR(80),
              stage VARCHAR(30) DEFAULT '即时盘', market VARCHAR(30) DEFAULT '大小球', league_name VARCHAR(30),
              rate DECIMAL(8,2) DEFAULT 91, recommend_minute INT, recommend_role VARCHAR(20) DEFAULT 'primary',
              is_latest TINYINT DEFAULT 1, result_status INT, published_at DATETIME,
              create_time DATETIME DEFAULT '2026-12-01 14:00:00', match_time DATETIME DEFAULT '2026-12-01 16:00:00')
            """);
        return db;
    }

    @Test
    void onlyRealPublishedIdsCanBeUnlocked() {
        var mapper = mock(TianwenUnlockMapper.class);
        for (String invalid : List.of("pm_nami_123", "0", "01", "-1", "9999999999999999999")) {
            assertThrows(ServiceException.class, () -> PublishedPickGuard.requirePublished(mapper, invalid));
        }
        verifyNoInteractions(mapper);
        assertThrows(ServiceException.class, () -> PublishedPickGuard.requirePublished(mapper, "99"));
        when(mapper.isPublished(42L)).thenReturn(true);
        assertDoesNotThrow(() -> PublishedPickGuard.requirePublished(mapper, "42"));
    }

    @Test
    void noBackfillNoDoubleCountAndPushOutsideDenominator() throws Exception {
        var config = configuration();
        try (var db = database(); var st = db.createStatement()) {
            st.execute("""
                INSERT INTO football_ai_recommend_record (id,match_id,result_status,home_team,guest_team) VALUES
                (1,'a',1,'A','B'), (2,'b',2,'C','D'), (3,'c',3,'E','F'), (4,'d',4,'G','H'),
                (5,'e',5,'I','J'), (6,'f',0,'K','L'), (7,'a',2,'A','B'), (8,'other',2,' a ','B'),
                (9,'g',1,null,null),(10,'h',1,null,null),(11,'i',1,null,null),(12,'j',1,null,null),
                (13,'k',1,null,null),(14,'l',1,null,null),(15,'m',1,null,null),(16,'n',1,null,null)
                """);
            st.execute("UPDATE football_ai_recommend_record SET model='nami',match_time='2026-12-01 16:00:08' WHERE id=8");
            st.execute("UPDATE football_ai_recommend_record SET published_at=match_time WHERE id=9");
            st.execute("UPDATE football_ai_recommend_record SET create_time=match_time WHERE id=10");
            st.execute("UPDATE football_ai_recommend_record SET recommend_role='reference' WHERE id=11");
            st.execute("UPDATE football_ai_recommend_record SET recommend_minute=3 WHERE id=12");
            st.execute("UPDATE football_ai_recommend_record SET stage='复盘' WHERE id=13");
            st.execute("UPDATE football_ai_recommend_record SET stage='滚球盘' WHERE id=14");
            st.execute("UPDATE football_ai_recommend_record SET rate=89.99 WHERE id=15");
            st.execute("UPDATE football_ai_recommend_record SET is_latest=0 WHERE id=16");
            String sql = config.getMappedStatement(NS+"selectOverview").getBoundSql(Map.of("q",Map.of())).getSql();
            try (ResultSet rs = st.executeQuery(sql)) {
                assertTrue(rs.next());
                assertEquals(6, rs.getInt("total"));
                assertEquals(5, rs.getInt("settled"));
                assertEquals(4, rs.getInt("decided"));
                assertEquals(2, rs.getInt("hit"));
                assertEquals(1, rs.getInt("push_count"));
                assertEquals(50, rs.getDouble("hit_rate"));
                assertEquals(60, rs.getDouble("non_loss_rate"));
                assertEquals(20, rs.getDouble("push_rate"));
            }
            String byModel = config.getMappedStatement(NS+"selectModelStats")
                    .getBoundSql(Map.of("q",Map.of("byModel",true))).getSql();
            int total = 0;
            try (var rs = st.executeQuery(byModel)) {
                while (rs.next()) total += rs.getInt("total");
            }
            assertEquals(7, total);
            String unlock = config.getMappedStatement("com.ruoyi.tianwen.mapper.TianwenUnlockMapper.isPublished")
                    .getBoundSql(Map.of("recommendationId",1L)).getSql();
            try (var stmt = db.prepareStatement(unlock)) {
                for (int id : List.of(1,7,9,10,11,12,13,14,15,16)) {
                    stmt.setLong(1,id);
                    try (var rs = stmt.executeQuery()) {
                        assertTrue(rs.next());
                        assertEquals(id == 1, rs.getBoolean(1));
                    }
                }
            }
            st.execute("UPDATE football_ai_recommend_record SET result_status=3");
            try (var rs = st.executeQuery(sql)) {
                assertTrue(rs.next());
                assertNull(rs.getObject("hit_rate"));
            }
        }
    }
}
