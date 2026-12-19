package org.jeecg.modules.airag.shreport.service;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.dynamic.datasource.annotation.DS;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.app.consts.AiAppConsts;
import org.jeecg.modules.airag.app.entity.AiragApp;
import org.jeecg.modules.airag.app.service.GeneralAgentAppService;
import org.jeecg.modules.airag.app.service.UnifiedChatSessionCodec;
import org.jeecg.modules.airag.app.service.UnifiedChatSessionStore;
import org.jeecg.modules.airag.shreport.entity.ShReportAgentSession;
import org.jeecg.modules.airag.shreport.mapper.ShReportAgentSessionMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 山洪报告助手会话兼容服务：统一会话存储（Redis）成为唯一主存储。
 * <p>
 * 原 sh_report_agent_session（一张图 PostgreSQL 库）保留为历史备份只读数据源，供一次性迁移使用；
 * 旧的 /sh/report/agent/sessions* 接口通过本类适配到统一会话列表，不再写入 PG。
 */
@Slf4j
@DS("shreport")
@Component
public class ShReportAgentSessionService {

    @Autowired
    private ShReportAgentSessionMapper sessionMapper;

    @Autowired
    private UnifiedChatSessionStore unifiedStore;

    @Autowired(required = false)
    private GeneralAgentAppService generalAgentAppService;

    @EventListener(ApplicationReadyEvent.class)
    public void initTable() {
        try {
            sessionMapper.createTableIfNotExists();
        } catch (Exception e) {
            log.error("创建山洪报告会话持久化表失败", e);
        }
    }

    /** 全部用户的原始会话行（统一会话历史一次性迁移用） */
    public List<ShReportAgentSession> listAll() {
        return sessionMapper.listAll();
    }

    /** 当前用户的报告会话列表（统一会话存储中带 reportContext 的会话，按更新时间倒序） */
    public List<JSONObject> list(String userId) {
        List<JSONObject> out = new ArrayList<>();
        if (StringUtils.isBlank(userId)) {
            return out;
        }
        for (JSONObject session : unifiedStore.listByUser(userId)) {
            if (session == null) {
                continue;
            }
            JSONObject rc = session.getJSONObject("reportContext");
            JSONObject flags = session.getJSONObject("reportFlags");
            boolean hasReport = (rc != null && !rc.isEmpty())
                    || (flags != null && Boolean.TRUE.equals(flags.getBoolean("hasReport")));
            if (!hasReport) {
                continue;
            }
            JSONObject s = new JSONObject(true);
            s.put("conversationId", session.getString("conversationId"));
            s.put("batchNo", rc == null ? null : rc.getString("batchNo"));
            s.put("lybm", rc == null ? null : rc.getString("lybm"));
            s.put("lymc", rc == null ? null : rc.getString("lymc"));
            s.put("modelId", StringUtils.defaultIfBlank(session.getString("modelId"), rc == null ? null : rc.getString("modelId")));
            s.put("modelLabel", StringUtils.defaultIfBlank(session.getString("modelLabel"), rc == null ? null : rc.getString("modelLabel")));
            s.put("title", session.getString("title"));
            s.put("messages", toLegacyMessages(session.getJSONArray("messages")));
            s.put("updateTime", session.getLongValue("updateTime"));
            s.put("archived", Boolean.TRUE.equals(session.getBoolean("archived")));
            out.add(s);
        }
        return out;
    }

    /** 报告会话摘要列表（不含消息，供工具查询最近一次报告进度） */
    public List<JSONObject> listSummaries(String userId) {
        List<JSONObject> out = new ArrayList<>();
        if (StringUtils.isBlank(userId)) {
            return out;
        }
        for (JSONObject session : unifiedStore.listByUser(userId)) {
            if (session == null || Boolean.TRUE.equals(session.getBoolean("archived"))) {
                continue;
            }
            JSONObject rc = session.getJSONObject("reportContext");
            if (rc == null || StringUtils.isBlank(rc.getString("batchNo"))) {
                continue;
            }
            JSONObject s = new JSONObject(true);
            s.put("conversationId", session.getString("conversationId"));
            s.put("batchNo", rc.getString("batchNo"));
            s.put("lybm", rc.getString("lybm"));
            s.put("lymc", rc.getString("lymc"));
            s.put("isLymc", firstText(rc.getString("lymc"), rc.getString("wsmc")));
            s.put("title", session.getString("title"));
            s.put("updateTime", session.getLongValue("updateTime"));
            out.add(s);
        }
        return out;
    }

    private static String firstText(String a, String b) {
        return StringUtils.isNotBlank(a) ? a : b;
    }

    /** 兼容保存：把消息并集并入统一会话（不再写 PG） */
    public void save(String userId, JSONObject s) {
        if (StringUtils.isBlank(userId) || s == null) {
            return;
        }
        String conversationId = s.getString("conversationId");
        if (StringUtils.isBlank(conversationId)) {
            return;
        }
        JSONObject session = unifiedStore.get(userId, conversationId);
        if (session == null) {
            if (unifiedStore.isDeleted(userId, conversationId)) {
                return;
            }
            session = unifiedStore.newSession(userId, conversationId);
            session.put("appId", resolveDefaultAppId());
            session.put("sessionType", "");
        }
        if (StringUtils.isNotBlank(s.getString("title")) && StringUtils.isBlank(session.getString("title"))) {
            session.put("title", s.getString("title"));
        }
        if (s.getBooleanValue("archived")) {
            session.put("archived", true);
        }
        JSONArray incoming = s.getJSONArray("messages");
        if (incoming != null) {
            session.put("messages", mergeMessages(session.getJSONArray("messages"), incoming));
        }
        long incomingTs = s.getLongValue("updateTime");
        long oldTs = session.getLongValue("updateTime");
        if (incomingTs > 0) {
            session.put("updateTime", Math.max(oldTs, incomingTs));
        }
        unifiedStore.save(userId, session, incomingTs <= 0);
    }

    public void delete(String userId, String conversationId) {
        unifiedStore.delete(userId, conversationId);
        try {
            sessionMapper.deleteByUserAndConversationId(userId, conversationId);
        } catch (Exception e) {
            log.debug("清理旧报告会话表记录失败 conv={}: {}", conversationId, e.getMessage());
        }
    }

    private JSONArray toLegacyMessages(JSONArray messages) {
        JSONArray out = new JSONArray();
        if (messages == null) {
            return out;
        }
        for (int i = 0; i < messages.size(); i++) {
            JSONObject msg = messages.getJSONObject(i);
            if (msg == null) {
                continue;
            }
            JSONObject copy = new JSONObject(true);
            copy.putAll(msg);
            copy.put("role", UnifiedChatSessionCodec.toUnifiedRole(msg.getString("role")));
            out.add(copy);
        }
        return out;
    }

    private JSONArray mergeMessages(JSONArray old, JSONArray incoming) {
        Map<String, JSONObject> byId = new LinkedHashMap<>();
        ingest(byId, old);
        ingest(byId, incoming);
        List<JSONObject> list = new ArrayList<>(byId.values());
        list.sort((a, b) -> Long.compare(a.getLongValue("time"), b.getLongValue("time")));
        JSONArray out = new JSONArray();
        out.addAll(list);
        return out;
    }

    private void ingest(Map<String, JSONObject> byId, JSONArray arr) {
        if (arr == null) {
            return;
        }
        for (int i = 0; i < arr.size(); i++) {
            JSONObject raw = arr.getJSONObject(i);
            if (raw == null || StringUtils.isBlank(raw.getString("role"))) {
                continue;
            }
            JSONObject msg = new JSONObject(true);
            msg.putAll(raw);
            String role = UnifiedChatSessionCodec.toUnifiedRole(msg.getString("role"));
            msg.put("role", role);
            long time = msg.getLongValue("time");
            if (time <= 0) {
                time = System.currentTimeMillis();
                msg.put("time", time);
            }
            String id = msg.getString("id");
            if (StringUtils.isBlank(id)) {
                id = UnifiedChatSessionStore.stableMessageId(role, StringUtils.defaultString(msg.getString("content"))) + "-" + time;
                msg.put("id", id);
            }
            if (!byId.containsKey(id)) {
                byId.put(id, msg);
            } else {
                JSONObject prev = byId.get(id);
                if (StringUtils.length(msg.getString("content")) > StringUtils.length(prev.getString("content"))) {
                    byId.put(id, msg);
                }
            }
        }
    }

    private String resolveDefaultAppId() {
        try {
            AiragApp general = generalAgentAppService == null ? null : generalAgentAppService.resolve();
            if (general != null && StringUtils.isNotBlank(general.getId())) {
                return general.getId();
            }
        } catch (Exception ignore) {
        }
        return AiAppConsts.DEFAULT_APP_ID;
    }
}