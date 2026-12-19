package org.jeecg.modules.airag.shreport.component;

import com.alibaba.fastjson.JSONObject;
import org.jeecg.modules.airag.app.service.UnifiedChatSessionStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 报告会话上下文门面：兼容读写统一会话 reportContext、runId/cancelled 与删除墓碑。
 */
class ShReportSessionStoreTest {

    private ShReportSessionStore sessionStore;
    private UnifiedChatSessionStore unifiedStore;

    @BeforeEach
    void setUp() {
        unifiedStore = new UnifiedChatSessionStore();
        sessionStore = new ShReportSessionStore();
        ReflectionTestUtils.setField(sessionStore, "unifiedStore", unifiedStore);
        ReflectionTestUtils.setField(sessionStore, "redisUtil", null);
    }

    @Test
    void contextStoredInUnifiedSessionReportContext() {
        unifiedStore.getOrCreate("admin", "conv-1");
        JSONObject ctx = sessionStore.getOrCreate("conv-1", "B-1");
        assertEquals("B-1", ctx.getString("batchNo"));
        ctx.put("lybm", "W1");
        ctx.put("lymc", "大崖沟流域");
        JSONObject pending = new JSONObject();
        pending.put("action", "generate");
        ctx.put("pendingAction", pending);
        sessionStore.save("conv-1", ctx);

        JSONObject unified = unifiedStore.get("admin", "conv-1");
        assertNotNull(unified);
        assertEquals("B-1", unified.getJSONObject("reportContext").getString("batchNo"));
        assertEquals("W1", unified.getJSONObject("reportContext").getString("lybm"));

        JSONObject loaded = sessionStore.get("conv-1");
        assertNotNull(loaded);
        assertEquals("大崖沟流域", loaded.getString("lymc"));
        assertEquals("generate", loaded.getJSONObject("pendingAction").getString("action"));
    }

    @Test
    void cancelledAndBeginRun() {
        unifiedStore.getOrCreate("admin", "conv-2");
        sessionStore.beginRun("conv-2");
        assertFalse(sessionStore.isCancelled("conv-2"));
        sessionStore.setCancelled("conv-2", true);
        assertTrue(sessionStore.isCancelled("conv-2"));
        sessionStore.beginRun("conv-2");
        assertFalse(sessionStore.isCancelled("conv-2"));
        JSONObject ctx = sessionStore.getOrCreate("conv-2", null);
        assertTrue(ctx.getLongValue("runId") >= 2);
    }

    @Test
    void deletedTombstoneBlocksResurrect() {
        unifiedStore.getOrCreate("admin", "conv-3");
        sessionStore.getOrCreate("conv-3", "B-3");
        JSONObject ctx = sessionStore.get("conv-3");
        ctx.put("lymc", "大崖沟");
        sessionStore.markSessionDeleted("admin", "conv-3");
        assertTrue(sessionStore.isSessionDeleted("admin", "conv-3"));
        sessionStore.save("conv-3", ctx);
        JSONObject after = unifiedStore.get("admin", "conv-3");
        assertNotNull(after);
        // 删除墓碑阻止落库：已删除会话不会被后台流结束时的保存复活/修改
        org.junit.jupiter.api.Assertions.assertNull(after.getJSONObject("reportContext").getString("lymc"));
    }
}