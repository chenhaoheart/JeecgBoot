package org.jeecg.modules.airag.router.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jeecg.modules.airag.router.config.AgentRouterProperties;
import org.jeecg.modules.airag.router.consts.RouteConstants;
import org.jeecg.modules.airag.router.entity.AgentRoute;
import org.jeecg.modules.airag.router.entity.AgentRouteEmbedding;
import org.jeecg.modules.airag.router.mapper.AgentRouteEmbeddingMapper;
import org.jeecg.modules.airag.router.model.RouteCandidate;
import org.jeecg.modules.airag.router.model.RouteContext;
import org.jeecg.modules.airag.router.model.RouteSettings;
import org.jeecg.modules.airag.router.model.RouteSnapshot;
import org.jeecg.modules.airag.router.model.RouteTrace;
import org.jeecg.modules.airag.router.spi.EmbeddingClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 第 2 层：语义路由。用户输入向量与路由示例/描述向量做 cosine 相似度比对，
 * 阈值全部来自 ai_agent_route_config（支持 ai_agent_route.thresholds 路由级覆盖）。
 * 向量缓存：ai_agent_route_embedding 持久化 + 内存 TTL 缓存；embedding 不可用时自动跳过本层。
 */
@Slf4j
@Component
public class SemanticRouteLayer {

    @Autowired(required = false)
    private AgentRouteEmbeddingMapper embeddingMapper;

    @Autowired(required = false)
    private EmbeddingClient embeddingClient;

    @Autowired
    private AgentRouterProperties properties;

    private final ConcurrentHashMap<String, CachedVector> memoryCache = new ConcurrentHashMap<>();

    @Data
    public static class SemanticResult {
        private List<RouteCandidate> ranked = new ArrayList<>();
        private List<RouteCandidate> decisionCandidates = new ArrayList<>();
        private boolean highConfidence;
        private String reason;
    }

    private static class CachedVector {
        float[] vector;
        long expiresAt;
    }

    public SemanticResult match(RouteContext ctx, RouteSnapshot snapshot, Set<String> allowedCodes, RouteTrace trace) {
        RouteSettings settings = snapshot.getSettings();
        if (embeddingClient == null) {
            trace.putCandidate(RouteConstants.LAYER_SEMANTIC, Map.of("status", "skipped", "reason", "embedding client unavailable"));
            return null;
        }
        String message = ctx == null ? "" : StringUtils.trimToEmpty(ctx.getUserMessage());
        if (message.isEmpty()) {
            return null;
        }
        Double highGlobal = settings.getDouble(RouteConstants.CFG_SEMANTIC_HIGH);
        Double midGlobal = settings.getDouble(RouteConstants.CFG_SEMANTIC_MID);
        Double marginGlobal = settings.getDouble(RouteConstants.CFG_SEMANTIC_MARGIN);
        if (highGlobal == null || midGlobal == null || marginGlobal == null) {
            trace.putCandidate(RouteConstants.LAYER_SEMANTIC, Map.of("status", "skipped", "reason", "semantic thresholds missing"));
            return null;
        }
        String modelId;
        float[] queryVector;
        try {
            modelId = embeddingClient.modelId();
            if (StringUtils.isBlank(modelId)) {
                trace.putCandidate(RouteConstants.LAYER_SEMANTIC, Map.of("status", "skipped", "reason", "embedding model unavailable"));
                return null;
            }
            queryVector = embeddingClient.embed(message);
        } catch (Exception e) {
            log.warn("[AgentRouter]语义层向量化失败，跳过语义层: {}", e.getMessage());
            trace.putCandidate(RouteConstants.LAYER_SEMANTIC, Map.of("status", "skipped", "reason", "embedding failed: " + e.getMessage()));
            return null;
        }
        if (queryVector == null || queryVector.length == 0) {
            trace.putCandidate(RouteConstants.LAYER_SEMANTIC, Map.of("status", "skipped", "reason", "empty query vector"));
            return null;
        }

        Map<String, AgentRouteEmbedding> dbVectors = loadDbVectors(modelId);
        String aggregate = StringUtils.defaultIfBlank(settings.getString(RouteConstants.CFG_SEMANTIC_AGGREGATE), "max");
        List<RouteCandidate> ranked = new ArrayList<>();
        for (AgentRoute route : snapshot.getRoutes()) {
            if (route == null || !RouteConstants.STATUS_ENABLE.equalsIgnoreCase(route.getStatus())
                    || !allowedCodes.contains(route.getCode())) {
                continue;
            }
            List<String> texts = buildRouteTexts(snapshot, route);
            if (texts.isEmpty()) {
                continue;
            }
            List<Double> similarities = new ArrayList<>();
            double best = -Double.MAX_VALUE;
            String bestText = null;
            for (String text : texts) {
                float[] vector = resolveRouteVector(route.getCode(), text, modelId, dbVectors);
                if (vector == null || vector.length == 0) {
                    continue;
                }
                double similarity = cosine(queryVector, vector);
                similarities.add(similarity);
                if (similarity > best) {
                    best = similarity;
                    bestText = text;
                }
            }
            if (similarities.isEmpty()) {
                continue;
            }
            double score = aggregate(similarities, aggregate);
            RouteCandidate candidate = new RouteCandidate(route.getCode(), route.getName(), score, bestText);
            ranked.add(candidate);
        }
        ranked.sort(Comparator.comparingDouble(RouteCandidate::getScore).reversed()
                .thenComparing(RouteCandidate::getRouteCode));
        if (ranked.isEmpty()) {
            trace.putCandidate(RouteConstants.LAYER_SEMANTIC, Map.of("status", "ok", "modelId", modelId, "top", List.of()));
            return null;
        }

        RouteCandidate top1 = ranked.get(0);
        double top1Score = top1.getScore();
        double top2Score = ranked.size() > 1 ? ranked.get(1).getScore() : 0.0;
        double margin = top1Score - top2Score;
        Double high = routeThreshold(snapshot, top1.getRouteCode(), RouteConstants.CFG_SEMANTIC_HIGH,
                "semantic_high_threshold", "semanticHigh", "semantic_high", "high");
        Double mid = routeThreshold(snapshot, top1.getRouteCode(), RouteConstants.CFG_SEMANTIC_MID,
                "semantic_mid_threshold", "semanticMid", "semantic_mid", "mid");
        Double marginThreshold = routeThreshold(snapshot, top1.getRouteCode(), RouteConstants.CFG_SEMANTIC_MARGIN,
                "semantic_margin_threshold", "semanticMargin", "semantic_margin", "margin");
        if (high == null) {
            high = highGlobal;
        }
        if (mid == null) {
            mid = midGlobal;
        }
        if (marginThreshold == null) {
            marginThreshold = marginGlobal;
        }
        boolean highRaw = top1Score >= high && margin >= marginThreshold;
        boolean shadowOnly = settings.getBoolean(RouteConstants.CFG_SEMANTIC_SHADOW_ONLY, false);
        boolean directEnabled = settings.getBoolean(RouteConstants.CFG_SEMANTIC_DIRECT_ENABLED, false)
                && !shadowOnly;

        SemanticResult result = new SemanticResult();
        result.setRanked(ranked);
        if (top1Score >= mid) {
            result.setDecisionCandidates(buildDecisionCandidates(ranked, mid, settings));
        }
        if (highRaw && directEnabled) {
            result.setHighConfidence(true);
            result.setReason(buildReason(settings, top1, top1Score));
        }

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("status", "ok");
        detail.put("modelId", modelId);
        detail.put("top", topCandidates(ranked, 10));
        detail.put("top1Score", top1Score);
        detail.put("top2Score", top2Score);
        detail.put("margin", margin);
        Map<String, Object> thresholds = new LinkedHashMap<>();
        thresholds.put("high", high);
        thresholds.put("mid", mid);
        thresholds.put("margin", marginThreshold);
        detail.put("thresholds", thresholds);
        detail.put("highRaw", highRaw);
        detail.put("directEnabled", directEnabled);
        detail.put("shadowOnly", shadowOnly);
        detail.put("decisionCandidates", result.getDecisionCandidates());
        trace.putCandidate(RouteConstants.LAYER_SEMANTIC, detail);
        return result;
    }

    private List<RouteCandidate> buildDecisionCandidates(List<RouteCandidate> ranked, double mid, RouteSettings settings) {
        Integer minCandidates = settings.getInt(RouteConstants.CFG_SEMANTIC_MIN_CANDIDATES);
        Integer maxCandidates = settings.getInt(RouteConstants.CFG_SEMANTIC_MAX_CANDIDATES);
        int max = maxCandidates == null || maxCandidates < 1 ? ranked.size() : maxCandidates;
        int min = minCandidates == null || minCandidates < 1 ? 0 : minCandidates;
        List<RouteCandidate> out = new ArrayList<>();
        for (RouteCandidate candidate : ranked) {
            if (candidate.getScore() >= mid && out.size() < max) {
                out.add(candidate);
            }
        }
        if (out.size() < min) {
            for (RouteCandidate candidate : ranked) {
                if (out.size() >= min || out.size() >= max) {
                    break;
                }
                if (!out.contains(candidate)) {
                    out.add(candidate);
                }
            }
        }
        return out;
    }

    private List<RouteCandidate> topCandidates(List<RouteCandidate> ranked, int limit) {
        if (ranked.size() <= limit) {
            return new ArrayList<>(ranked);
        }
        return new ArrayList<>(ranked.subList(0, limit));
    }

    private String buildReason(RouteSettings settings, RouteCandidate top, double score) {
        String template = settings.getString(RouteConstants.CFG_SEMANTIC_REASON_TEMPLATE);
        if (StringUtils.isNotBlank(template)) {
            return template.replace("{name}", StringUtils.defaultString(top.getName(), top.getRouteCode()))
                    .replace("{score}", String.format(Locale.ROOT, "%.3f", score));
        }
        return top.getRouteCode() + ":" + String.format(Locale.ROOT, "%.3f", score);
    }

    private Double routeThreshold(RouteSnapshot snapshot, String routeCode, String globalKey, String... routeKeys) {
        Map<String, Object> routeThresholds = snapshot.getThresholds().get(routeCode);
        if (routeThresholds != null) {
            for (String key : routeKeys) {
                Object value = routeThresholds.get(key);
                if (value instanceof Number number) {
                    return number.doubleValue();
                }
                if (value != null && StringUtils.isNotBlank(value.toString())) {
                    try {
                        return Double.parseDouble(value.toString().trim());
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        return snapshot.getSettings().getDouble(globalKey);
    }

    private List<String> buildRouteTexts(RouteSnapshot snapshot, AgentRoute route) {
        List<String> texts = new ArrayList<>();
        List<String> examples = snapshot.getExamples().get(route.getCode());
        if (examples != null) {
            for (String example : examples) {
                if (StringUtils.isNotBlank(example)) {
                    texts.add(example.trim());
                }
            }
        }
        StringBuilder descriptor = new StringBuilder();
        if (StringUtils.isNotBlank(route.getName())) {
            descriptor.append(route.getName().trim());
        }
        if (StringUtils.isNotBlank(route.getDescription())) {
            descriptor.append('\n').append(route.getDescription().trim());
        }
        if (StringUtils.isNotBlank(route.getWhenToUse())) {
            descriptor.append('\n').append(route.getWhenToUse().trim());
        }
        if (descriptor.length() > 0) {
            texts.add(descriptor.toString());
        }
        return texts;
    }

    private Map<String, AgentRouteEmbedding> loadDbVectors(String modelId) {
        Map<String, AgentRouteEmbedding> map = new HashMap<>();
        if (embeddingMapper == null) {
            return map;
        }
        try {
            List<AgentRouteEmbedding> rows = embeddingMapper.selectList(new LambdaQueryWrapper<AgentRouteEmbedding>()
                    .eq(AgentRouteEmbedding::getModelId, modelId));
            if (rows != null) {
                for (AgentRouteEmbedding row : rows) {
                    if (row != null && StringUtils.isNotBlank(row.getRouteCode()) && StringUtils.isNotBlank(row.getExampleHash())) {
                        map.put(row.getRouteCode() + "|" + row.getExampleHash(), row);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[AgentRouter]读取路由示例向量缓存失败: {}", e.getMessage());
        }
        return map;
    }

    private float[] resolveRouteVector(String routeCode, String text, String modelId, Map<String, AgentRouteEmbedding> dbVectors) {
        String hash = sha256(text);
        String cacheKey = modelId + "|" + routeCode + "|" + hash;
        float[] cached = getMemory(cacheKey);
        if (cached != null) {
            return cached;
        }
        AgentRouteEmbedding row = dbVectors.get(routeCode + "|" + hash);
        if (row != null) {
            float[] vector = parseVector(row.getEmbedding());
            if (vector != null && vector.length > 0) {
                putMemory(cacheKey, vector);
                return vector;
            }
        }
        try {
            float[] vector = embeddingClient.embed(text);
            if (vector == null || vector.length == 0) {
                return null;
            }
            saveVector(routeCode, hash, text, modelId, vector, row);
            putMemory(cacheKey, vector);
            return vector;
        } catch (Exception e) {
            log.warn("[AgentRouter]路由示例向量化失败 route={} hash={}: {}", routeCode, hash, e.getMessage());
            return null;
        }
    }

    private void saveVector(String routeCode, String hash, String text, String modelId, float[] vector, AgentRouteEmbedding existing) {
        if (embeddingMapper == null) {
            return;
        }
        try {
            String embeddingJson = JSON.toJSONString(vector);
            if (existing != null) {
                existing.setExampleText(text);
                existing.setEmbedding(embeddingJson);
                existing.setUpdateTime(new Date());
                embeddingMapper.updateById(existing);
            } else {
                AgentRouteEmbedding row = new AgentRouteEmbedding();
                row.setId(UUID.randomUUID().toString().replace("-", ""));
                row.setRouteCode(routeCode);
                row.setExampleHash(hash);
                row.setExampleText(text);
                row.setModelId(modelId);
                row.setEmbedding(embeddingJson);
                row.setUpdateTime(new Date());
                embeddingMapper.insert(row);
            }
        } catch (Exception e) {
            // 并发写入唯一键冲突等不影响本次路由
            log.debug("[AgentRouter]保存路由示例向量缓存失败 route={}: {}", routeCode, e.getMessage());
        }
    }

    private float[] getMemory(String key) {
        CachedVector cached = memoryCache.get(key);
        if (cached == null) {
            return null;
        }
        if (cached.expiresAt < System.currentTimeMillis()) {
            memoryCache.remove(key);
            return null;
        }
        return cached.vector;
    }

    private void putMemory(String key, float[] vector) {
        int ttl = properties == null ? 60 : properties.getEmbeddingCacheTtlSeconds();
        if (ttl <= 0) {
            return;
        }
        CachedVector cached = new CachedVector();
        cached.vector = vector;
        cached.expiresAt = System.currentTimeMillis() + ttl * 1000L;
        memoryCache.put(key, cached);
    }

    static float[] parseVector(String json) {
        if (StringUtils.isBlank(json)) {
            return null;
        }
        try {
            JSONArray arr = JSON.parseArray(json);
            if (arr == null || arr.isEmpty()) {
                return null;
            }
            float[] vector = new float[arr.size()];
            for (int i = 0; i < arr.size(); i++) {
                Object value = arr.get(i);
                if (value instanceof Number number) {
                    vector[i] = number.floatValue();
                } else {
                    vector[i] = Float.parseFloat(String.valueOf(value));
                }
            }
            return vector;
        } catch (Exception e) {
            return null;
        }
    }

    static double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) {
            return 0.0;
        }
        double dot = 0.0;
        double normA = 0.0;
        double normB = 0.0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        if (normA == 0.0 || normB == 0.0) {
            return 0.0;
        }
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    private static double aggregate(List<Double> scores, String aggregate) {
        if (scores == null || scores.isEmpty()) {
            return 0.0;
        }
        if ("top2_mean".equalsIgnoreCase(aggregate)) {
            List<Double> sorted = new ArrayList<>(scores);
            sorted.sort(Comparator.reverseOrder());
            if (sorted.size() == 1) {
                return sorted.get(0);
            }
            return (sorted.get(0) + sorted.get(1)) / 2.0;
        }
        double max = -Double.MAX_VALUE;
        for (Double score : scores) {
            if (score > max) {
                max = score;
            }
        }
        return max;
    }

    static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString((text == null ? "" : text).hashCode());
        }
    }
}