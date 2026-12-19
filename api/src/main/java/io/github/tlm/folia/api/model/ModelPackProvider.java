package io.github.tlm.folia.api.model;

import java.util.Collection;

/*
 * 外部模型包适配接口：YSM 转换插件、模型包插件或其他女仆模型来源实现此接口，
 * 把已经注册到 BetterModel 的模型暴露给本插件的模型选择页。
 *
 * 实现方在插件启用时调用 ModelPackRegistry#register(ModelPackProvider)}，
 * 停用/重载时调用 ModelPackRegistry#unregister(String)}。本插件不会主动加载
 * .ysm} 文件；YSM 模型需先转换为 BetterModel 可读取的 .bbmodel}。
 */
public interface ModelPackProvider {

    /* 分类 id：也是模型 id 的 namespace，例如 my_pack}。 */
    String namespace();

    /* 分类显示名；空时显示 namespace。 */
    String displayName();

    /* 该模型包提供的模型；每项必须对应 BetterModel 中已存在的模型键。 */
    Collection<ExternalModel> models();
}
