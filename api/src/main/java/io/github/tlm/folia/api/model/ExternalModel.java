package io.github.tlm.folia.api.model;

/*
 * 一个已经由外部模型插件载入 BetterModel 的女仆模型。
 *
 * betterModelKey} 必须是 BetterModel 中实际存在的模型键；本插件只负责把它列进
 * 女仆模型选择页、分类和权限判断，不重复解析模型文件。
 *



 */
public record ExternalModel(String modelId, String betterModelKey, String displayName) {

    public ExternalModel {
        if (modelId == null || modelId.isBlank()) {
            throw new IllegalArgumentException("modelId must not be blank");
        }
        if (betterModelKey == null || betterModelKey.isBlank()) {
            throw new IllegalArgumentException("betterModelKey must not be blank");
        }
        displayName = displayName == null ? "" : displayName;
    }
}
