package io.github.tlm.folia.open;

import io.papermc.paper.datapack.Datapack;
import io.papermc.paper.datapack.DiscoveredDatapack;
import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;

/**
 * 在数据包发现阶段释放并注册手写的 TLM 附魔数据包。
 *
 * <p>注册必须发生在 {@code DATAPACK_DISCOVERY}：附魔是注册表内容，发现阶段结束后服务端才开始
 * 构建注册表，普通插件 onEnable 已经太晚。因此走 Paper 的 bootstrapper（见 paper-plugin.yml），
 * 在插件本体启用前把 jar 内静态 JSON 释放到插件数据目录并交给 {@code DatapackRegistrar}。</p>
 *
 * <p>数据包不是必需包，也不写入世界目录：注册名固定为 {@link MaidEnchantmentPack#PACK_NAME}，
 * 以 TOP 位置发现并默认启用；服主已有的同名/同 ID 内容不会被删除，只会因注册表条目冲突在日志中体现。
 * 发现阶段的释放/注册失败只记录错误并继续引导，避免在这一步直接中断启动；但捕获无法覆盖后续的
 * 注册表加载：已释放文件若被服主改坏，原版加载器仍可能在解析该数据包时阻塞服务端启动。</p>
 */
public final class MaidEnchantmentBootstrap implements PluginBootstrap {

    @Override
    public void bootstrap(BootstrapContext context) {
        context.getLifecycleManager().registerEventHandler(LifecycleEvents.DATAPACK_DISCOVERY, event -> {
            ComponentLogger logger = context.getLogger();
            try {
                MaidEnchantmentPack.Release release = MaidEnchantmentPack.release(
                        context.getDataDirectory(),
                        relative -> MaidEnchantmentBootstrap.class.getResourceAsStream(
                                "/datapacks/" + MaidEnchantmentPack.PACK_NAME + "/" + relative));
                logger.info("[附魔包] 释放完成：新写 {} 个，升级 {} 个，未变 {} 个 -> {}",
                        release.written(), release.updated(), release.unchanged(), release.directory());
                if (!release.preserved().isEmpty()) {
                    logger.warn("[附魔包] 检测到服主修改，已保留且不会覆盖：{}", release.preserved());
                }
                if (!release.usable()) {
                    // jar 内缺少白名单文件：注册不完整数据包只会得到难以定位的注册表错误，这里直接跳过。
                    logger.error("[附魔包] jar 内缺少数据包文件 {}，本次启动不注册附魔数据包；"
                            + "服务器会缺少 touhou_little_maid 三附魔。", release.missing());
                    return;
                }
                // 数据包名由 Paper 组合为 <插件名>/<id>；先查重，避免多次发现事件重复注册同一包。
                String discoveredName = context.getPluginMeta().getName() + "/" + MaidEnchantmentPack.PACK_NAME;
                if (event.registrar().hasPackDiscovered(discoveredName)) {
                    logger.info("[附魔包] 数据包 {} 已在本次发现中注册，跳过重复注册", discoveredName);
                    return;
                }
                DiscoveredDatapack discovered = event.registrar().discoverPack(
                        context.getPluginMeta(), release.directory(), MaidEnchantmentPack.PACK_NAME,
                        // Paper 的 autoEnableOnServerStart 会映射成 PackSelectionConfig.required；
                        // 在注册表未构建时 required 包参与 Pack.equals，会触发 Adventure 组件比较的 NPE。
                        // PluginPackSource.shouldAddAutomatically() 已返回 true，无需再标记 required。
                        options -> options.position(false, Datapack.Position.TOP));
                if (discovered == null) {
                    // Paper 在注册表未就绪时可能返回空（26.2 曾按 Adventure 标题比较包名）；按失败处理并继续启动。
                    logger.error("[附魔包] 数据包 {} 注册未返回结果，本次启动不提供 TLM 附魔。",
                            MaidEnchantmentPack.PACK_NAME);
                    return;
                }
                logger.info("[附魔包] 已发现数据包 {}（{} 个文件，默认启用）",
                        MaidEnchantmentPack.PACK_NAME, MaidEnchantmentPack.FILES.size());
            } catch (Throwable failure) {
                // 在发现阶段抛出异常会中断整个引导流程；隔离本次释放/注册错误，避免错版 API/链接错误拖垮启动。
                // 已释放但被服主改坏的 JSON 仍会在后续注册表加载时由原版解析，本捕获无法兜底。
                if (failure instanceof VirtualMachineError vm) {
                    throw vm;
                }
                logger.error("[附魔包] 释放或注册数据包失败，本次启动不提供 TLM 附魔", failure);
            }
        });
    }
}
