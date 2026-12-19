package io.github.tlm.folia.api;

import java.io.IOException;
import java.util.Map;

/** 导入模型的手办和选模列表预览。由 MaidTalesCore 完成资源安装后注册。 */
@FunctionalInterface
public interface GarageKitPreviewService {

    /**
     * 在工作线程同步发布一份完整清单。空清单表示移除所有导入预览。
     *
     * @param sources 模型完整 ID 到清单条目 JSON 的映射，包含 key 和相对路径 preview_path。
     *                调用期间不得修改。
     * @return 单个模型绘制失败而回退到默认图标的数量
     * @throws IOException 服务已停用或整批发布失败，此时调用方应中止生成资源包
     */
    int refresh(Map<String, String> sources) throws IOException;
}
