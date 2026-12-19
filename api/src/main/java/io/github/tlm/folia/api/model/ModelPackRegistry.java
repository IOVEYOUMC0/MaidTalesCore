package io.github.tlm.folia.api.model;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/*
 * 外部模型包注册表：只保存内存映射，线程安全；模型选择页每次渲染时读取最新快照。
 */
public final class ModelPackRegistry {

    private static final Map<String, ModelPackProvider> PROVIDERS = new ConcurrentHashMap<>();
    private static final Map<String, ExternalModel> BY_KEY = new ConcurrentHashMap<>();
    private static final Map<String, ExternalModel> BY_ID = new ConcurrentHashMap<>();

    private ModelPackRegistry() {
    }

    /* 注册/替换一个模型包；相同 namespace 的旧包会被替换。 */
    public static void register(ModelPackProvider provider) {
        if (provider == null || provider.namespace() == null || provider.namespace().isBlank()) {
            throw new IllegalArgumentException("provider namespace must not be blank");
        }
        String namespace = provider.namespace().trim();
        PROVIDERS.put(namespace, provider);
        rebuildIndexes();
    }

    /* 按 namespace 注销；不存在时忽略。 */
    public static void unregister(String namespace) {
        if (namespace == null || PROVIDERS.remove(namespace.trim()) == null) {
            return;
        }
        rebuildIndexes();
    }

    /* 当前模型包快照。 */
    public static List<ModelPackProvider> providers() {
        return List.copyOf(PROVIDERS.values());
    }

    /* 所有外部模型快照。 */
    public static Collection<ExternalModel> models() {
        return List.copyOf(BY_ID.values());
    }

    /* BetterModel 键 → 外部模型；没有注册时返回 null。 */
    public static ExternalModel byBetterModelKey(String key) {
        return key == null ? null : BY_KEY.get(key);
    }

    /* 模型 id → 外部模型；没有注册时返回 null。 */
    public static ExternalModel byModelId(String modelId) {
        return modelId == null ? null : BY_ID.get(modelId);
    }

    private static synchronized void rebuildIndexes() {
        Map<String, ExternalModel> byKey = new LinkedHashMap<>();
        Map<String, ExternalModel> byId = new LinkedHashMap<>();
        List<ModelPackProvider> ordered = new ArrayList<>(PROVIDERS.values());
        ordered.sort(java.util.Comparator.comparing(ModelPackProvider::namespace));
        for (ModelPackProvider provider : ordered) {
            Collection<ExternalModel> models;
            try {
                models = provider.models();
            } catch (RuntimeException ex) {
                continue;
            }
            if (models == null) {
                continue;
            }
            for (ExternalModel model : models) {
                if (model == null || byKey.containsKey(model.betterModelKey())
                        || byId.containsKey(model.modelId())) {
                    continue;
                }
                byKey.put(model.betterModelKey(), model);
                byId.put(model.modelId(), model);
            }
        }
        BY_KEY.clear();
        BY_KEY.putAll(byKey);
        BY_ID.clear();
        BY_ID.putAll(byId);
    }
}
