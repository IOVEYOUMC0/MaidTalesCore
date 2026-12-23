package io.github.tlm.folia.open;

import io.github.tlm.folia.api.BoardGame;
import io.github.tlm.folia.api.GarageKitPreviewService;
import io.github.tlm.folia.open.board.MobileChessGame;
import io.github.tlm.folia.open.board.XqwlightGame;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.util.Map;

/**
 * MaidTalesCore 前置（B）。
 *
 * <p>职责：
 * <ol>
 *   <li>把 jar 内的转换产物释放到 CraftEngine / BetterModel / 自身数据目录；</li>
 *   <li>写入内容协议版本（{@code runtime/protocol.txt}）；</li>
 *   <li>注册棋盘服务，为导入模型提供手办预览。</li>
 * </ol>
 *
 * <p>本插件不包含任何 A 的业务逻辑，也不依赖 A；缺失 A 时仍可独立启动并释放资产。
 * 代码许可见 LICENSE（GPL-2.0），素材许可见 LICENSE-ASSETS（CC BY-NC-SA 4.0）。
 */
public final class OpenPlugin extends JavaPlugin {

    static final String ADMIN = "maidtalescore.admin";
    static final String LEGACY_ADMIN = "xiaomengmaidlib.admin";

    private final Object previewLock = new Object();
    private volatile GarageKitPreviewService previews;

    /** 兼容原有直接调用入口。新调用方通过 ServicesManager 获取当前服务。 */
    public int refreshGarageKitPreviews(Map<String, String> sources) throws IOException {
        GarageKitPreviewService service = previews;
        if (service == null) throw new IOException("Garage kit previews unavailable");
        return service.refresh(sources);
    }

    private final class PreviewSession implements GarageKitPreviewService {
        private final ImportedGarageKitPreviews renderer =
                new ImportedGarageKitPreviews(getDataFolder().toPath(), getLogger());

        private void requireActive() throws IOException {
            if (previews != this || !isEnabled()) throw new IOException("Garage kit previews unavailable");
        }

        @Override
        public int refresh(Map<String, String> sources) throws IOException {
            // 停服线程只撤销入口。已开始的发布可以收尾，排队的旧请求不能跨启用周期写文件。
            synchronized (previewLock) {
                requireActive();
                var result = renderer.refresh(sources);
                requireActive();
                getLogger().info("[手办] 导入图标生成 " + result.rendered()
                        + "，缓存命中 " + result.cached() + "，回退 " + result.failed());
                return result.failed();
            }
        }
    }

    @Override
    public void onEnable() {
        boolean installed = AssetsInstaller.installChecked(this, false);
        var messages = new Messages(this);
        var packMenu = new PackMenu(this, messages);
        getServer().getPluginManager().registerEvents(packMenu, this);

        XqwlightGame xqwlight = new XqwlightGame();
        MobileChessGame mobile = new MobileChessGame();
        var services = getServer().getServicesManager();
        if (installed) {
            previews = new PreviewSession();
            services.register(GarageKitPreviewService.class, previews, this, ServicePriority.Normal);
        }
        services.register(BoardGame.class, xqwlight, this, ServicePriority.Normal);
        services.register(BoardGame.class, mobile, this, ServicePriority.Normal);

        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
                event -> event.registrar().register("tlmlib", messages.raw("command.description"),
                        java.util.List.of("maidtalescore", "xiaomenglib"), new TlmLibCommand(this, packMenu, messages)));
        var manager = getServer().getPluginManager();
        for (String node : java.util.List.of(ADMIN, LEGACY_ADMIN)) {
            if (manager.getPermission(node) == null) {
                manager.addPermission(new org.bukkit.permissions.Permission(
                        node, messages.raw("command.permission"), org.bukkit.permissions.PermissionDefault.OP));
            }
        }

        if (installed) {
            getLogger().info("已启用开源内容包（协议 " + io.github.tlm.folia.api.TLMContentContract.PROTOCOL_VERSION + "）");
        }
        getLogger().info("已注册棋类服务：" + xqwlight.id() + " / " + mobile.id());
    }

    @Override
    public void onDisable() {
        GarageKitPreviewService service = previews;
        previews = null;
        if (service != null) getServer().getServicesManager().unregister(GarageKitPreviewService.class, service);
    }
}
