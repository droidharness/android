package dev.droidharness.core.agent;

import dev.droidharness.core.json.Json;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 模型列表解析。两种常见返回形状都吃掉：
 *
 * <ul>
 *   <li>OpenAI 兼容 {@code GET /v1/models}：{@code {"data":[{"id":"gpt-4o-mini"}, ...]}}</li>
 *   <li>Ollama 原生 {@code GET /api/tags}：{@code {"models":[{"name":"qwen2.5:7b"}, ...]}}</li>
 * </ul>
 *
 * 解析失败不抛异常，返回空表——调用方用"列表为空"表示拉不到。
 */
public final class ModelList {

    private ModelList() {
    }

    public static List<String> parse(String json) {
        Set<String> out = new LinkedHashSet<>();
        if (json == null || json.isBlank()) {
            return new ArrayList<>();
        }
        Map<String, Object> root;
        try {
            root = Json.asObject(Json.parse(json));
        } catch (RuntimeException e) {
            return new ArrayList<>();
        }

        collect(root.get("data"), "id", out);
        collect(root.get("models"), "name", out);
        return new ArrayList<>(out);
    }

    private static void collect(Object array, String key, Set<String> out) {
        if (!(array instanceof List<?> list)) {
            return;
        }
        for (Object item : list) {
            if (!(item instanceof Map<?, ?>)) {
                continue;
            }
            Map<String, Object> rec = Json.asObject(item);
            if (rec.get(key) instanceof String s && !s.isBlank()) {
                out.add(s.trim());
            }
        }
    }
}
