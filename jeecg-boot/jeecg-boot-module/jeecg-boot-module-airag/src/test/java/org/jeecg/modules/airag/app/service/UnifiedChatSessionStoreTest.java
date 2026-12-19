package org.jeecg.modules.airag.app.service;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import org.jeecg.modules.airag.app.vo.ChatConversation;
import org.jeecg.modules.airag.common.vo.MessageHistory;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 统一会话存储（本机内存降级路径）的读写、索引排序、删除墓碑、报告上下文与旧格式转换用例。
 */
class UnifiedChatSessionStoreTest {

    private final UnifiedChatSessionStore store = new UnifiedChatSessionStore();

    @Test
    void createSaveListAndDeleteSession() {
        JSONObject session = store.getOrCreate("admin", "conv-1");
        session.put("title", "第一次对话");
        session.put("appId", "app-1");
        JSONArray messages = new JSONArray();
        JSONObject user = new JSONObject();
        user.put("id", "m1");
        user.put("role", "user");
        user.put("content", "你好");
        user.put("time", 1000L);
        messages.add(user);
        session.put("messages", messages);
        store.save("admin", session, false);
        store.save("admin", session);

        JSONObject loaded = store.get("admin", "conv-1");
        assertNotNull(loaded);
        assertEquals("第一次对话", loaded.getString("title"));
        assertEquals(1, loaded.getJSONArray("messages").size());
        assertEquals("admin", store.ownerOf("conv-1"));

        List<JSONObject> list = store.listByUser("admin");
        assertEquals(1, list.size());
        assertEquals("conv-1", list.get(0).getString("conversationId"));

        store.delete("admin", "conv-1");
        assertNull(store.get("admin", "conv-1"));
        assertTrue(store.isDeleted("admin", "conv-1"));
        assertTrue(store.listByUser("admin").isEmpty());

        // 删除墓碑：后台流结束后再写回也不会复活
        JSONObject zombie = store.newSession("admin", "conv-1");
        zombie.put("title", "复活");
        store.save("admin", zombie);
        assertNull(store.get("admin", "conv-1"));
    }

    @Test
    void reportContextSharesSameSessionJson() {
        JSONObject rc = store.getOrCreateReportContext("admin", "conv-report", "B100");
        assertEquals("B100", rc.getString("batchNo"));
        assertNotNull(rc.getJSONArray("history"));
        rc.put("lybm", "WFD001");
        rc.put("lymc", "大崖沟流域");
        rc.put("thought", "deep");
        JSONObject usage = new JSONObject();
        usage.put("calls", 2);
        usage.put("totalTokens", 300);
        rc.put("usage", usage);
        store.saveReportContext("admin", "conv-report", rc);

        JSONObject session = store.get("admin", "conv-report");
        assertNotNull(session);
        assertEquals("大崖沟流域", session.getJSONObject("reportContext").getString("lymc"));
        assertEquals("deep", session.getString("thoughtLevel"));
        assertEquals(300, session.getJSONObject("usage").getIntValue("totalTokens"));
        assertTrue(session.getJSONObject("reportFlags").getBooleanValue("hasReport"));
    }

    @Test
    void runIdAndCancelledControl() {
        store.getOrCreate("admin", "conv-run");
        store.beginRun("admin", "conv-run");
        store.beginRun("admin", "conv-run");
        JSONObject session = store.get("admin", "conv-run");
        assertEquals(2L, session.getLongValue("runId"));
        assertFalse(store.isCancelled("admin", "conv-run"));

        store.setCancelled("admin", "conv-run", true);
        assertTrue(store.isCancelled("admin", "conv-run"));

        store.beginRun("admin", "conv-run");
        assertFalse(store.isCancelled("admin", "conv-run"));
    }

    @Test
    void codecConvertsLegacyConversationAndPreservesMessageExtras() {
        MessageHistory history = MessageHistory.builder()
                .conversationId("conv-1")
                .role("ai")
                .content("旧回复")
                .datetime("2026-12-19 10:00:00")
                .build();
        ChatConversation legacy = new ChatConversation();
        legacy.setId("conv-1");
        legacy.setTitle("旧会话");
        legacy.setMessages(List.of(history));
        JSONObject session = UnifiedChatSessionCodec.toUnifiedFromLegacyConversation(legacy, "app-1");
        assertNotNull(session);
        assertEquals("app-1", session.getString("appId"));
        JSONObject msg = session.getJSONArray("messages").getJSONObject(0);
        assertEquals("assistant", msg.getString("role"));
        assertNotNull(msg.getString("id"));

        ChatConversation conversation = UnifiedChatSessionCodec.toConversation(session, true);
        assertEquals("旧会话", conversation.getTitle());
        assertEquals(1, conversation.getMessages().size());
        assertEquals("ai", conversation.getMessages().get(0).getRole());

        // 回写保持统一消息 id 与扩展字段
        JSONObject extra = new JSONObject();
        extra.put("sources", new JSONArray());
        msg.put("sources", extra.getJSONArray("sources"));
        conversation.getMessages().get(0).setContent("新回复");
        UnifiedChatSessionCodec.applyConversationToSession(conversation, session, null);
        JSONObject saved = session.getJSONArray("messages").getJSONObject(0);
        assertEquals(msg.getString("id"), saved.getString("id"));
        assertEquals("新回复", saved.getString("content"));
        assertNotNull(saved.getJSONArray("sources"));
    }
}