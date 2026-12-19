package io.github.tlm.converter.convert;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.tlm.converter.bedrock.BedrockAnimation;
import io.github.tlm.converter.bedrock.BedrockGeometry;
import io.github.tlm.converter.molang.MolangNormalizer;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Bedrock 几何体 + 动画 → Blockbench {@code .bbmodel}（free 格式，format_version 5.0），供 BetterModel 加载。
 *
 * <p>坐标换算与 Blockbench 自带的 Bedrock 导入器一致：Bedrock 几何体相对 Java/Blockbench 是 X 轴镜像的，
 * 所以位置取 {@code -x}，旋转取 {@code (-x, -y, z)}。动画关键帧按同一规则换算：
 * 位置取 {@code -x}，旋转取 {@code (-x, -y, z)}，缩放不变，见 {@link #keyframe}。
 *
 * <p>两处刻意偏离 Blockbench 导入结果，都是为了让 BetterModel 生成的 Java 物品模型可用：
 * <ul>
 *   <li>Box UV 在这里展开为逐面 UV（含镜像处理），输出 {@code box_uv=false}，不依赖下游再推导；</li>
 *   <li>带自身旋转的立方体被包进一个以立方体旋转点为原点的子骨骼，立方体本身不旋转。
 *       Java 物品模型的元素只支持单轴受限角度旋转，而骨骼旋转由 display 实体的变换矩阵承担，
 *       角度任意。原模组渲染器对旋转立方体也是同样处理（单独建一个 BedrockPart）。</li>
 * </ul>
 */
public final class BbModelWriter {

    private static final String[] FACES = {"north", "east", "south", "west", "up", "down"};

    private final String modelName;
    private final BedrockGeometry geometry;
    private final byte[] texturePng;
    private final BufferedImage textureImage;
    private final List<BedrockAnimation> animations;

    /** 骨骼名 → 骨骼对应的 group uuid，动画按它挂接。 */
    private final Map<String, String> boneUuids = new HashMap<>();

    /** 关键帧数据点改写器；记录被替换成常量的引用，供清单汇总。 */
    private final MolangNormalizer molang = new MolangNormalizer();

    /**
     * 初始应隐藏的骨骼名（有效隐藏）。BetterModel 3.5.0 运行时不会把 bbmodel 的 group visibility 应用到
     * display 上（实测 cirno 隐藏 0 个），所以这份列表写进清单，由插件生成模型后主动隐藏。
     * 这里包含「自身被脚本隐藏」与「祖先被隐藏后继承」两种情况。
     */
    private final List<String> hiddenBones = new java.util.ArrayList<>();

    /**
     * 自身被脚本隐藏的骨骼 id（不含祖先继承）。运行时祖先恢复显示时，需要据此把只被继承隐藏的
     * 子部件重新显示（例如挂在 {@code chestPlate} 下的第二张脸）。
     */
    private final List<String> selfHiddenBones = new java.util.ArrayList<>();

    /** 同名骨骼去重改名表：原名 → 实际 id（只记录发生改名的项），运行时按它把动画骨骼名映射到实际骨骼。 */
    private final Map<String, String> boneAliases = new LinkedHashMap<>();

    public List<String> hiddenBones() {
        return hiddenBones;
    }

    public List<String> selfHiddenBones() {
        return selfHiddenBones;
    }

    public Map<String, String> boneAliases() {
        return boneAliases;
    }

    /**
     * 状态贴片前移量（模型像素）。眨眼/受伤/祈求/睡觉等贴片是零厚度平面，与脸面只差 0.001 像素：
     * 原版整模型同一矩阵绘制不会深度冲突；BetterModel 每根骨骼是独立 display 实体并逐骨插值，
     * 该间隙会被插值/浮点误差吃掉，表现为闭眼贴片与脸上眼睛互穿。沿模型 -Z 前移固定量规避。
     */
    static final float OVERLAY_Z_OFFSET = 0.20f;

    /**
     * 眼睛/表情贴片的逐层前移量（模型像素）。同一张脸上有多层零厚度平面时，
     * 仅给统一偏移仍会共面，因此按图层分层：基础眼 < 眼睛 < 眼睑 < 高光/瞳孔 < 眨眼。
     * 只处理零厚度平面，避免移动护甲、背包等实体部件。
     */
    private static float overlayOffset(String boneName) {
        String name = boneName.toLowerCase(java.util.Locale.ROOT);
        // 单位是模型像素。过大的前移会让眨眼/眼睑贴片在斜视角下明显浮离脸面；
        // 0.20 以内足以避开深度冲突，同时保持贴片贴合。
        if (name.contains("blink") || name.contains("hurt") || name.contains("begshow") || name.contains("sleepshow")) {
            return 0.20f;
        }
        if (name.contains("pupil") || name.contains("dot") || name.contains("iris") || name.contains("highlight")) {
            return 0.14f;
        }
        if (name.contains("public")) {
            return 0.12f;
        }
        if (name.contains("lash") || name.contains("eyelid")) {
            return 0.10f;
        }
        if (name.contains("brow") || name.contains("mouth")) {
            return 0.08f;
        }
        if (name.contains("eye")) {
            return 0.06f;
        }
        return 0f;
    }

    /** 本模型里被替换为常量的 Molang 引用（如 {@code ysm.head_yaw}），需要运行时程序化补回。 */
    public java.util.Set<String> replacedMolang() {
        return molang.replaced();
    }

    /** 模型声明的程序化动画（.js），用于推导骨骼初始可见性，见 {@link DefaultVisibility}。 */
    private final java.util.Set<String> scripts;

    /** 手持物骨骼名：ri_ / li_ 前缀是 BetterModel 的主手 / 副手物品标签。 */
    public static final String HAND_ITEM_RIGHT = "ri_tlm_item_right";
    public static final String HAND_ITEM_LEFT = "li_tlm_item_left";

    /** 是否生成手持物骨骼（只有女仆模型需要）。 */
    private boolean handItems;

    public BbModelWriter withHandItems() {
        this.handItems = true;
        return this;
    }

    public BbModelWriter(String modelName, BedrockGeometry geometry, byte[] texturePng,
                         List<BedrockAnimation> animations, java.util.Collection<String> scripts) throws IOException {
        this.modelName = modelName;
        this.geometry = geometry;
        this.texturePng = texturePng;
        this.textureImage = ImageIO.read(new ByteArrayInputStream(texturePng));
        if (textureImage == null) {
            throw new IOException("无法读取模型贴图：" + modelName);
        }
        this.animations = animations;
        this.scripts = java.util.Set.copyOf(scripts);
    }

    public JsonObject write() {
        JsonObject root = new JsonObject();

        JsonObject meta = new JsonObject();
        meta.addProperty("format_version", "5.0");
        meta.addProperty("model_format", "free");
        meta.addProperty("box_uv", false);
        root.add("meta", meta);
        root.addProperty("name", modelName);

        JsonObject resolution = new JsonObject();
        resolution.addProperty("width", geometry.textureWidth());
        resolution.addProperty("height", geometry.textureHeight());
        root.add("resolution", resolution);

        JsonArray elements = new JsonArray();
        JsonArray groups = new JsonArray();
        JsonArray outliner = buildHierarchy(elements, groups);
        root.add("elements", elements);
        root.add("groups", groups);
        root.add("outliner", outliner);

        JsonArray textures = new JsonArray();
        textures.add(texture());
        root.add("textures", textures);

        JsonArray animationArray = new JsonArray();
        for (BedrockAnimation animation : animations) {
            animationArray.add(animation(animation));
        }
        root.add("animations", animationArray);
        return root;
    }

    // ---------------------------------------------------------------- 层级

    private JsonArray buildHierarchy(JsonArray elements, JsonArray groups) {
        // 部分模型存在同名骨骼（如 kurokoma_saki 的两个 leftHair）。BetterModel 按 uuid 建索引，
        // 同名会撞 key。这里给后出现的同名骨骼加 _2、_3 后缀，几何体各自保留在原位；
        // 动画与子骨骼的 parent 引用按原名解析到最后一个同名骨骼（与原模组 HashMap 覆盖语义一致）。
        List<BedrockGeometry.Bone> bones = geometry.bones();
        String[] ids = new String[bones.size()];
        Map<String, Integer> seen = new HashMap<>();
        Map<String, String> lastIdByName = new HashMap<>();
        for (int i = 0; i < bones.size(); i++) {
            String name = bones.get(i).name();
            int count = seen.merge(name, 1, Integer::sum);
            ids[i] = count == 1 ? name : name + "_" + count;
            lastIdByName.put(name, ids[i]);
        }
        for (Map.Entry<String, Integer> entry : seen.entrySet()) {
            if (entry.getValue() > 1) {
                boneAliases.put(entry.getKey(), lastIdByName.get(entry.getKey()));
            }
        }
        for (Map.Entry<String, String> entry : lastIdByName.entrySet()) {
            boneUuids.put(entry.getKey(), uuid("group:" + entry.getValue()));
        }

        boolean[] visible = effectiveVisibility(bones, ids, lastIdByName);
        // 原模组 NewModelReader 用 HashMap<骨骼名, BedrockPart>：同名骨骼只有最后一个进入渲染树，
        // 前面的同名骨骼及其立方体会被孤儿化。这里保持同样语义，避免眼睛/头发等同名部件画两层。
        boolean[] renderable = new boolean[ids.length];
        for (int i = 0; i < ids.length; i++) {
            renderable[i] = ids[i].equals(lastIdByName.get(bones.get(i).name()));
            if (!renderable[i]) {
                continue;
            }
            boolean self = DefaultVisibility.visible(bones.get(i).name(), scripts);
            if (!self) {
                selfHiddenBones.add(ids[i]);
            }
            if (!visible[i]) {
                hiddenBones.add(ids[i]);
            }
        }
        // 背篓模型带玩家参考网格；只保留背篓本体，避免在女仆背上渲染一个完整玩家。
        if (modelName.contains("backpack")) {
            for (String helper : List.of("player", "head", "body", "leftArm", "rightArm", "leftLeg", "rightLeg")) {
                String helperId = lastIdByName.get(helper);
                if (helperId != null) {
                    selfHiddenBones.add(helperId);
                    hiddenBones.add(helperId);
                }
            }
        }
        // YSM 的 Root 可能是 MRoot 的子骨骼（Root.parent=MRoot），此时 MRoot 才是渲染根；
        // 只有 MRoot 与 Root 各自为根、互为镜像副本时才是可隐藏的重复层。
        // 之前无条件隐藏 MRoot 会把整棵 Root 子树隐藏，表现为切换模型后完全不可见。
        String mRootId = lastIdByName.get("MRoot");
        String rootId = lastIdByName.get("Root");
        if (mRootId != null && rootId != null) {
            BedrockGeometry.Bone mRoot = null;
            BedrockGeometry.Bone root = null;
            for (BedrockGeometry.Bone candidate : bones) {
                if (mRoot == null && candidate.name().equals("MRoot")) {
                    mRoot = candidate;
                }
                if (root == null && candidate.name().equals("Root")) {
                    root = candidate;
                }
            }
            boolean rootIsChildOfMRoot = root != null && "MRoot".equals(root.parent());
            boolean mRootIsRoot = mRoot != null && mRoot.parent() == null;
            if (mRootIsRoot && !rootIsChildOfMRoot) {
                if (!selfHiddenBones.contains(mRootId)) {
                    selfHiddenBones.add(mRootId);
                }
                if (!hiddenBones.contains(mRootId)) {
                    hiddenBones.add(mRootId);
                }
            }
        }

        // 先为每根骨骼建好 outliner 节点，再按 parent 挂接；与 JSON 中的出现顺序无关
        Map<String, JsonObject> nodes = new LinkedHashMap<>();
        for (int i = 0; i < bones.size(); i++) {
            if (!renderable[i]) {
                continue;
            }
            BedrockGeometry.Bone bone = bones.get(i);
            String groupUuid = uuid("group:" + ids[i]);
            groups.add(group(groupUuid, ids[i], bone.pivot(), bone.rotation(), visible[i]));

            JsonObject node = outlinerNode(groupUuid);
            JsonArray children = node.getAsJsonArray("children");
            int index = 0;
            float namedOffset = overlayOffset(bone.name());
            int flatLayer = 0;
            for (BedrockGeometry.Cube cube : bone.cubes()) {
                String cubeName = ids[i] + "#" + index++;
                // 眼睛/表情贴片（零厚度平面）与脸面共面，沿模型 -Z 分层前移，
                // 避免 BetterModel 独立 display 实体之间的深度冲突。
                // 未命中的零厚度片（头发卡片、作者贴片）也给极小前移，防止与父面共面闪烁。
                boolean flat = isFlat(cube);
                // 同一骨骼里的多张零厚度贴片必须逐层错开；全部固定 0.02 仍会共面闪烁。
                float overlayOffset = !flat ? 0f : namedOffset > 0f ? namedOffset : 0.02f * (++flatLayer);
                float[] pivot = cube.pivot() != null ? cube.pivot() : bone.pivot();
                if (overlayOffset > 0f) {
                    // 贴片几何与旋转点一起前移，保证贴片绕正确枢轴旋转。
                    pivot = new float[]{pivot[0], pivot[1], pivot[2] - overlayOffset};
                }
                float[] cubeRotation = cube.rotation();
                if (cubeRotation != null && !isZero(cubeRotation)) {
                    // 与 Blockbench Bedrock 导入器一致：旋转立方体包一层以 cube pivot 为原点的
                    // 子骨骼。BetterModel 的元素旋转轴/顺序与 Blockbench group 不完全一致，
                    // 直接写 element.rotation 会让床头、斜角床板等部件歪斜或站立。
                    // 包装组名以 tlmcube_ 开头：清单校验按该前缀识别「由可见祖先决定状态」的
                    // 旋转包装组，不要求它出现在 hidden_bones 里。
                    String wrapperUuid = uuid("group:" + cubeName + ":rotation");
                    groups.add(group(wrapperUuid, "tlmcube_" + cubeName, pivot, cubeRotation, true));
                    JsonObject wrapper = outlinerNode(wrapperUuid);
                    wrapper.getAsJsonArray("children").add(
                            cube(elements, cubeName, cube, pivot, overlayOffset, namedOffset > 0f));
                    children.add(wrapper);
                } else {
                    children.add(cube(elements, cubeName, cube, pivot, overlayOffset, namedOffset > 0f));
                }
            }
            nodes.put(ids[i], node);
        }
        if (this.handItems) {
            addHandItem(groups, nodes, lastIdByName, true);
            addHandItem(groups, nodes, lastIdByName, false);
        }

        JsonArray outliner = new JsonArray();
        for (int i = 0; i < bones.size(); i++) {
            if (!renderable[i]) {
                continue;
            }
            BedrockGeometry.Bone bone = bones.get(i);
            JsonObject node = nodes.get(ids[i]);
            String parentId = bone.parent() == null ? null : lastIdByName.get(bone.parent());
            JsonObject parent = parentId == null ? null : nodes.get(parentId);
            // 自己挂自己（骨骼 parent 写成自身名）会形成环，按根骨骼处理
            if (parent != null && parent != node) {
                parent.getAsJsonArray("children").add(node);
            } else {
                outliner.add(node);
            }
        }
        return outliner;
    }

    /**
     * 每根骨骼的实际初始可见性：自身按 {@link DefaultVisibility}，再继承祖先。
     * BetterModel 每根骨骼是独立的 display 实体，父骨骼隐藏不会连带子骨骼，所以这里显式向下传递。
     */
    private boolean[] effectiveVisibility(List<BedrockGeometry.Bone> bones, String[] ids, Map<String, String> lastIdByName) {
        Map<String, Integer> indexById = new HashMap<>();
        for (int i = 0; i < ids.length; i++) {
            indexById.put(ids[i], i);
        }
        Boolean[] memo = new Boolean[bones.size()];
        boolean[] out = new boolean[bones.size()];
        for (int i = 0; i < bones.size(); i++) {
            out[i] = resolveVisible(i, bones, indexById, lastIdByName, memo, 0);
        }
        return out;
    }

    private boolean resolveVisible(int i, List<BedrockGeometry.Bone> bones, Map<String, Integer> indexById,
                                   Map<String, String> lastIdByName, Boolean[] memo, int depth) {
        if (memo[i] != null) {
            return memo[i];
        }
        BedrockGeometry.Bone bone = bones.get(i);
        boolean self = DefaultVisibility.visible(bone.name(), scripts);
        String parentId = bone.parent() == null ? null : lastIdByName.get(bone.parent());
        Integer parent = parentId == null ? null : indexById.get(parentId);
        // depth 上限防止异常数据形成的父子环
        boolean result = parent == null || parent == i || depth > 64
                ? self
                : self && resolveVisible(parent, bones, indexById, lastIdByName, memo, depth + 1);
        memo[i] = result;
        return result;
    }

    /**
     * 手持物骨骼：BetterModel 的 {@code ri_ / li_} 标签骨骼会显示实体主手 / 副手物品。
     * 挂在手部骨骼下随手臂运动，位置对照原模组渲染层（Bedrock 空间，单位像素，y 向上）：
     * <ul>
     *   <li>Gecko {@code RightHandLocator}：GeckoLayerMaidHeld 平移 (0, -1, -1.6) 后绕 X 转 -90°；</li>
     *   <li>{@code armRightPositioningBone}：LayerMaidHeldItem 换算后为 (0, -1, -2)；</li>
     *   <li>普通 {@code armRight}：LayerMaidHeldItem 换算后为 (∓1, -8.4, -2)，即手掌末端。</li>
     * </ul>
     * 物品朝向与 BetterModel 自带 steve 模型的 {@code pri_right_item} 一致（bbmodel 中 x 旋转 -90°）。
     */
    private void addHandItem(JsonArray groups, Map<String, JsonObject> nodes, Map<String, String> lastIdByName,
                             boolean right) {
        String side = right ? "Right" : "Left";
        String[][] candidates = {
                {side + "HandLocator", "0", "-1", "-1.6"},
                {"arm" + side + "PositioningBone", "0", "-1", "-2"},
                {"arm" + side, right ? "-1" : "1", "-8.4", "-2"},
        };
        for (String[] candidate : candidates) {
            String id = lastIdByName.get(candidate[0]);
            if (id == null) {
                continue;
            }
            BedrockGeometry.Bone hand = null;
            for (BedrockGeometry.Bone bone : geometry.bones()) {
                if (bone.name().equals(candidate[0])) {
                    hand = bone;
                }
            }
            if (hand == null || !nodes.containsKey(id)) {
                continue;
            }
            float[] pivot = {
                    hand.pivot()[0] + Float.parseFloat(candidate[1]),
                    hand.pivot()[1] + Float.parseFloat(candidate[2]),
                    hand.pivot()[2] + Float.parseFloat(candidate[3])
            };
            String name = right ? HAND_ITEM_RIGHT : HAND_ITEM_LEFT;
            String uuid = uuid("group:" + name);
            // 原版 LayerMaidHeldItem 先绕 X -90°，再绕 Y +180°；group 会镜像前两轴，
            // 所以传入 (90,-180,0) 得到 bbmodel 的 (-90,+180,0)。
            groups.add(group(uuid, name, pivot, new float[]{90, -180, 0}, true));
            nodes.get(id).getAsJsonArray("children").add(outlinerNode(uuid));
            return;
        }
    }

    private JsonObject group(String uuid, String name, float[] pivot, float[] rotation, boolean visible) {
        JsonObject group = new JsonObject();
        group.addProperty("uuid", uuid);
        group.addProperty("name", name);
        group.add("origin", vec(-pivot[0], pivot[1], pivot[2]));
        group.add("rotation", rotation == null ? vec(0, 0, 0) : vec(-rotation[0], -rotation[1], rotation[2]));
        group.addProperty("export", true);
        group.addProperty("visibility", visible);
        group.add("children", new JsonArray());
        return group;
    }

    /**
     * 扫帚模型追加两个 BetterModel 座位骨骼：
     * {@code p_broom_driver} 可操控驾驶位，{@code sp_broom_maid} 为不可操控的女仆位。
     * 坐标按原模组 EntityBroom#getPassengerAttachmentPoint：横向 ±0.35 格、下沉 0.3125 格；
     * Bedrock/Blockbench 的 X 轴相对 Java 镜像，所以写入前对横向取负。
     */
    public static void addBroomSeats(JsonObject bbmodel) {
        JsonArray groups = bbmodel.getAsJsonArray("groups");
        JsonArray outliner = bbmodel.getAsJsonArray("outliner");
        // 原版两个乘客：索引 0 驾驶位横向 +0.35，索引 1 女仆位横向 -0.35，y=-0.3125。
        // 这里 pivot 用 Bedrock 像素；group() 会再取 -x，所以驾驶位传 -5.6。
        addSeatGroup(groups, outliner, "p_broom_driver", -5.6f, -5.0f, 0.0f);
        addSeatGroup(groups, outliner, "sp_broom_maid", 5.6f, -5.0f, 0.0f);
    }

    /** Restores the picnic basket's atlas faces that are transparent in the source cube UVs. */
    public static void fixPicnicBasketFaces(JsonObject bbmodel) {
        JsonArray elements = bbmodel.getAsJsonArray("elements");
        if (elements == null) {
            return;
        }
        for (JsonElement raw : elements) {
            JsonObject element = raw.getAsJsonObject();
            String name = element.has("name") ? element.get("name").getAsString() : "";
            if (!name.equals("bb#0") && !name.equals("bb2#0")) {
                continue;
            }
            JsonObject faces = element.getAsJsonObject("faces");
            if (faces == null || !faces.has("east") || !faces.has("west") || !faces.has("up")) {
                continue;
            }
            faces.getAsJsonObject("east").add("uv", uv(109, 31, 123, 40));
            faces.getAsJsonObject("west").add("uv", uv(123, 31, 109, 40));
            faces.getAsJsonObject("down").add("uv", faces.getAsJsonObject("up").get("uv").deepCopy());
        }
    }

    private static void addSeatGroup(JsonArray groups, JsonArray outliner, String name,
                                     float bedX, float bedY, float bedZ) {
        String uuid = UUID.nameUUIDFromBytes(("group:" + name).getBytes(StandardCharsets.UTF_8)).toString();
        JsonObject group = new JsonObject();
        group.addProperty("uuid", uuid);
        group.addProperty("name", name);
        // 与 group() 一致：Bedrock -> Blockbench/Java 是 X 镜像。
        group.add("origin", vec(-bedX, bedY, bedZ));
        group.add("rotation", vec(0.0f, 0.0f, 0.0f));
        group.addProperty("export", true);
        group.addProperty("visibility", true);
        group.add("children", new JsonArray());
        groups.add(group);
        outliner.add(outlinerNode(uuid));
    }

    private static JsonObject outlinerNode(String uuid) {
        JsonObject node = new JsonObject();
        node.addProperty("uuid", uuid);
        node.addProperty("isOpen", true);
        node.add("children", new JsonArray());
        return node;
    }

    // ---------------------------------------------------------------- 立方体

    /**
     * 写入一个立方体元素并返回其 uuid（outliner 用 uuid 字符串引用元素）。
     *
     * @param overlayOffset 沿模型 -Z 前移的距离
     * @param faceOverlay 脸部图层可以通过透明的反面避免与下面的图层叠画
     */
    private String cube(JsonArray elements, String name, BedrockGeometry.Cube cube, float[] origin,
                        float overlayOffset, boolean faceOverlay) {
        float[] o = cube.origin();
        float[] s = cube.size();
        String uuid = uuid("cube:" + name);

        JsonObject element = new JsonObject();
        element.addProperty("uuid", uuid);
        element.addProperty("name", name);
        element.addProperty("type", "cube");
        element.addProperty("box_uv", false);
        // Bedrock 允许立方体边长为负（等价于沿该轴镜像），此时 origin+size 会小于 origin。
        // 直接当 to 用会让 to < from，UV 展开随之算出负坐标，客户端渲染成黑紫棋盘格，
        // 所以先按各轴取最小/最大值得到规范的 [from, to]。
        float[] from = {-Math.max(o[0], o[0] + s[0]), Math.min(o[1], o[1] + s[1]), Math.min(o[2], o[2] + s[2])};
        float[] to = {-Math.min(o[0], o[0] + s[0]), Math.max(o[1], o[1] + s[1]), Math.max(o[2], o[2] + s[2])};
        if (overlayOffset > 0f) {
            // 模型前向为 -Z；从/到一起前移保持零厚度与 UV 不变。
            from[2] -= overlayOffset;
            to[2] -= overlayOffset;
        }
        element.add("from", vec(from[0], from[1], from[2]));
        element.add("to", vec(to[0], to[1], to[2]));
        element.add("origin", vec(-origin[0], origin[1], origin[2]));
        if (cube.inflate() != 0) {
            element.addProperty("inflate", cube.inflate());
        }
        JsonObject faces = cube.faceUv() != null ? perFaceUv(cube) : boxUv(cube);
        copyOppositeFaces(faces, cube, faceOverlay);
        element.add("faces", faces);
        elements.add(element);
        return uuid;
    }

    /** 零厚度平面：任意一个轴为 0 的面片都需要补对侧面，否则从背面看会被剔除。 */
    private static boolean isFlat(BedrockGeometry.Cube cube) {
        return Math.abs(cube.size()[0]) < 1.0e-4f
                || Math.abs(cube.size()[1]) < 1.0e-4f
                || Math.abs(cube.size()[2]) < 1.0e-4f;
    }

    /**
     * 薄片判定阈值（像素）。不大于 0.1 像素的厚度只有 1/160 格，渲染上等同平面；
     * 模型包里大量贴片用 0.005、0.025 这类厚度而不是精确 0，必须一并按薄片处理。
     */
    private static final float THIN_EPSILON = 0.1f;

    /** 沿每个薄轴补齐对侧面；两个轴都薄的细条也需要补齐两组侧面。 */
    private void copyOppositeFaces(JsonObject faces, BedrockGeometry.Cube cube, boolean faceOverlay) {
        float[] size = cube.size();
        for (int i = 0; i < 3; i++) {
            float thickness = Math.abs(Math.abs(size[i]) + 2 * cube.inflate());
            if (!(thickness <= THIN_EPSILON)) {
                continue;
            }
            switch (i) {
                case 0 -> copyOppositeFace(faces, "east", "west");
                case 1 -> copyOppositeFace(faces, "up", "down");
                case 2 -> {
                    if (!faceOverlay) {
                        copyOppositeFace(faces, "north", "south");
                    }
                }
            }
        }
    }

    /**
     * Box UV 展开为逐面 UV，规则与 Blockbench 一致（宽高深取整，原模组渲染器同样用 floor）。
     * 镜像时东西两面互换，且每个面的 u 方向翻转。
     */
    private static JsonObject boxUv(BedrockGeometry.Cube cube) {
        float u = cube.uv()[0];
        float v = cube.uv()[1];
        // 与 Blockbench Cube#updateUV 的 box_uv 展开完全一致：
        // east/west 先画深度列，up/down 使用负尺寸表达翻转，south 在最后。
        float w = Math.abs((float) Math.floor(cube.size()[0]));
        float h = Math.abs((float) Math.floor(cube.size()[1]));
        float d = Math.abs((float) Math.floor(cube.size()[2]));
        Map<String, float[]> rects = new LinkedHashMap<>();
        rects.put("east", new float[]{u, v + d, u + d, v + d + h});
        rects.put("west", new float[]{u + d + w, v + d, u + d + w + d, v + d + h});
        rects.put("up", new float[]{u + d + w, v + d, u + d, v});
        rects.put("down", new float[]{u + d + w + w, v, u + d + w, v + d});
        rects.put("south", new float[]{u + d + w + d, v + d, u + d + w + d + w, v + d + h});
        rects.put("north", new float[]{u + d, v + d, u + d + w, v + d + h});

        if (cube.mirror()) {
            for (float[] rect : rects.values()) {
                float swap = rect[0];
                rect[0] = rect[2];
                rect[2] = swap;
            }
            float[] east = rects.get("east");
            rects.put("east", rects.get("west"));
            rects.put("west", east);
        }

        JsonObject faces = new JsonObject();
        for (String face : FACES) {
            faces.add(face, face(rects.get(face)));
        }
        return faces;
    }

    /**
     * 逐面 UV：Bedrock 的 {uv, uv_size} → [u1, v1, u2, v2]。
     * BetterModel 要求六个面齐全（缺面会让整个加载流程中止），
     * 所以缺失或零尺寸的面也要输出，只是不挂贴图，不会被渲染。
     */
    private static JsonObject perFaceUv(BedrockGeometry.Cube cube) {
        JsonObject faces = new JsonObject();
        for (String face : FACES) {
            // 原模组 FaceUVsItem#getFace 对 Java 方向做了镜像：
            // Bedrock east/west、up/down 在 Java 侧分别落到 west/east、down/up。
            // .bbmodel 的面名是 Blockbench 方向，几何已经做过 X 镜像，UV 也必须跟着换面。
            float[] uv = cube.faceUv().get(bedrockFace(face));
            if (uv == null || (uv[2] == 0 && uv[3] == 0)) {
                faces.add(face, emptyFace());
                continue;
            }
            // uv_size 也可能为负（镜像面），归一化成左上/右下两个角
            // 原模组 FaceItem#getRotatedUVs 直接使用 uv + uv_size 的角点顺序；
            // 负 uv_size 表示反向取样，不能归一化成 min/max，否则 38 个默认模型的 21k 面会翻错。
            // BetterModel 的 Float4.isValid 只校验 0..16，所以这里保留原角点顺序，
            // 仅当角点真的落到负坐标时才回退到 min/max，避免整面被丢弃。
            float u1 = uv[0];
            float v1 = uv[1];
            float u2 = uv[0] + uv[2];
            float v2 = uv[1] + uv[3];
            if (u1 < 0 || v1 < 0 || u2 < 0 || v2 < 0) {
                float oldU1 = u1;
                float oldV1 = v1;
                float oldU2 = u2;
                float oldV2 = v2;
                u1 = Math.min(oldU1, oldU2);
                v1 = Math.min(oldV1, oldV2);
                u2 = Math.max(oldU1, oldU2);
                v2 = Math.max(oldV1, oldV2);
            }
            // 与 Blockbench 的 Bedrock 导入器一致：up/down 面把 uv 的两个角点对调。
            // 这一步只改贴图方向，不改面名；面名是否互换见 bedrockFace。
            if ("up".equals(face) || "down".equals(face)) {
                float swapU = u1;
                float swapV = v1;
                u1 = u2;
                v1 = v2;
                u2 = swapU;
                v2 = swapV;
            }
            JsonObject faceJson = face(new float[]{u1, v1, u2, v2});
            int rotation = cube.faceRotation().getOrDefault(bedrockFace(face), 0);
            if (rotation != 0) {
                faceJson.addProperty("rotation", rotation);
            }
            faces.add(face, faceJson);
        }
        return faces;
    }

    private void copyOppositeFace(JsonObject faces, String first, String second) {
        JsonObject a = faces.getAsJsonObject(first);
        JsonObject b = faces.getAsJsonObject(second);
        if (a.has("texture") != b.has("texture")) {
            faces.add(a.has("texture") ? second : first, (a.has("texture") ? a : b).deepCopy());
            return;
        }
        boolean aVisible = hasVisiblePixels(a);
        boolean bVisible = hasVisiblePixels(b);
        if (aVisible == bVisible) {
            return;
        }
        // 对侧面有相反的顶点顺序。翻转相应 UV 轴，让两面的像素落在同一处。
        faces.add(aVisible ? second : first, reverseFace(aVisible ? a : b, first.equals("up")));
    }

    private static JsonObject reverseFace(JsonObject front, boolean vertical) {
        JsonObject back = front.deepCopy();
        int rotation = back.has("rotation") ? back.get("rotation").getAsInt() : 0;
        boolean flipV = vertical ^ (rotation % 180 != 0);
        int index = flipV ? 1 : 0;
        JsonArray uv = back.getAsJsonArray("uv");
        var start = uv.get(index);
        uv.set(index, uv.get(index + 2));
        uv.set(index + 2, start);
        return back;
    }

    private record Side(String face, String reverse, int axis, boolean positive) {}

    private static final List<Side> SIDES = List.of(
            new Side("west", "east", 0, false), new Side("east", "west", 0, true),
            new Side("down", "up", 1, false), new Side("up", "down", 1, true),
            new Side("north", "south", 2, false), new Side("south", "north", 2, true));

    /**
     * 背包镂空外层的内壁与外壁共面。对侧壁可能另有图案，不能直接改写其 UV。
     * 归一化后再展开到原骨骼内，保留空白面、旋转中心和原有显示实体数量。
     */
    void addCutoutBackfaces(JsonObject model) {
        JsonArray elements = model.getAsJsonArray("elements");
        Map<String, JsonArray> parents = new HashMap<>();
        indexParents(model.getAsJsonArray("outliner"), parents);
        int count = elements.size();
        for (int i = 0; i < count; i++) {
            JsonObject cube = elements.get(i).getAsJsonObject();
            if (!cube.has("inflate") || cube.get("inflate").getAsFloat() <= 0) continue;
            float inflate = cube.get("inflate").getAsFloat();
            float[] min = new float[3], max = new float[3];
            boolean thin = false;
            for (int axis = 0; axis < 3; axis++) {
                float start = cube.getAsJsonArray("from").get(axis).getAsFloat();
                float end = cube.getAsJsonArray("to").get(axis).getAsFloat();
                // 先排除已有两侧贴图的平面（包括膨胀后增厚的功能背包零件）。
                thin |= end - start <= THIN_EPSILON;
                min[axis] = start - inflate;
                max[axis] = end + inflate;
            }
            if (thin) continue;
            JsonObject faces = cube.getAsJsonObject("faces");
            var visible = SIDES.stream().filter(side -> hasVisiblePixels(faces.getAsJsonObject(side.face()))).toList();
            if (visible.isEmpty() || visible.size() == SIDES.size()) continue;
            JsonArray siblings = parents.get(cube.get("uuid").getAsString());
            if (siblings == null) {
                throw new IllegalStateException(modelName + " missing parent for " + cube.get("name"));
            }
            for (Side side : visible) {
                int axis = side.axis();
                float[] from = min.clone(), to = max.clone();
                if (side.positive()) from[axis] = to[axis];
                else to[axis] = from[axis];
                String name = cube.get("name").getAsString() + "_inside_" + side.face();
                String id = uuid("cube:" + name);
                JsonObject plane = cube.deepCopy();
                plane.addProperty("name", name);
                plane.addProperty("uuid", id);
                plane.remove("inflate");
                plane.add("from", vec(from[0], from[1], from[2]));
                plane.add("to", vec(to[0], to[1], to[2]));
                JsonObject reverse = new JsonObject();
                JsonObject face = faces.getAsJsonObject(side.face());
                for (String key : FACES) {
                    reverse.add(key, key.equals(side.reverse()) ? reverseFace(face, axis == 1) : emptyFace());
                }
                plane.add("faces", reverse);
                elements.add(plane);
                siblings.add(id);
            }
        }
    }

    private static void indexParents(JsonArray children, Map<String, JsonArray> parents) {
        for (var child : children) {
            if (child.isJsonObject()) indexParents(child.getAsJsonObject().getAsJsonArray("children"), parents);
            else parents.put(child.getAsString(), children);
        }
    }

    private boolean hasVisiblePixels(JsonObject face) {
        if (!face.has("texture")) {
            return false;
        }
        JsonArray uv = face.getAsJsonArray("uv");
        double u1 = uv.get(0).getAsDouble(), v1 = uv.get(1).getAsDouble();
        double u2 = uv.get(2).getAsDouble(), v2 = uv.get(3).getAsDouble();
        if (u1 == u2 || v1 == v2) {
            return false;
        }
        double scaleX = (double) textureImage.getWidth() / geometry.textureWidth();
        double scaleY = (double) textureImage.getHeight() / geometry.textureHeight();
        int left = (int) Math.floor(Math.min(u1, u2) * scaleX);
        int top = (int) Math.floor(Math.min(v1, v2) * scaleY);
        int right = Math.min(textureImage.getWidth(), (int) Math.ceil(Math.max(u1, u2) * scaleX));
        int bottom = Math.min(textureImage.getHeight(), (int) Math.ceil(Math.max(v1, v2) * scaleY));
        for (int y = top; y < bottom; y++) {
            for (int x = left; x < right; x++) {
                if ((textureImage.getRGB(x, y) >>> 24) != 0) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * .bbmodel/Blockbench 面名 → Bedrock 模型包面名。
     *
     * <p>up/down 必须同名取用：立方体的 from/to 只对 X 做了镜像，Y 未取反，所以 bbmodel 的
     * up 面就是 Bedrock 的 up 面。早期这里连 up/down 也互换（照搬原模组渲染器，但那是给
     * Y 轴翻转过的 ModelPart 用的），导致所有模型的上下贴图互换。</p>
     */
    private static String bedrockFace(String face) {
        return switch (face) {
            case "east" -> "west";
            case "west" -> "east";
            default -> face;
        };
    }

    private static JsonObject emptyFace() {
        JsonObject face = new JsonObject();
        JsonArray uv = new JsonArray();
        for (int i = 0; i < 4; i++) {
            uv.add(0);
        }
        // 不写 texture 字段：BetterModel 自带的 steve.bbmodel 里无贴图面就是这种写法
        face.add("uv", uv);
        return face;
    }

    private static JsonObject face(float[] rect) {
        JsonObject face = new JsonObject();
        JsonArray uv = new JsonArray();
        for (float f : rect) {
            // BetterModel 的 UV 必须落在非负区间；极少数旧模型/镜像面会算出负角点，
            // 直接写会让整面被丢弃。夹到 0 只会让该面最多缩到贴图边缘，不会整面消失。
            uv.add(Math.max(0f, f));
        }
        face.add("uv", uv);
        face.addProperty("texture", 0);
        return face;
    }

    // ---------------------------------------------------------------- 贴图

    private JsonObject texture() {
        JsonObject texture = new JsonObject();
        texture.addProperty("uuid", uuid("texture"));
        texture.addProperty("name", modelName + ".png");
        texture.addProperty("id", "0");
        texture.addProperty("width", geometry.textureWidth());
        texture.addProperty("height", geometry.textureHeight());
        texture.addProperty("uv_width", geometry.textureWidth());
        texture.addProperty("uv_height", geometry.textureHeight());
        texture.addProperty("render_mode", "default");
        texture.addProperty("visible", true);
        texture.addProperty("internal", true);
        texture.addProperty("source", "data:image/png;base64," + Base64.getEncoder().encodeToString(texturePng));
        return texture;
    }

    // ---------------------------------------------------------------- 动画

    private JsonObject animation(BedrockAnimation animation) {
        JsonObject json = new JsonObject();
        json.addProperty("uuid", uuid("animation:" + animation.name()));
        json.addProperty("name", animation.name());
        json.addProperty("loop", switch (animation.loop()) {
            case LOOP -> "loop";
            case HOLD -> "hold";
            case ONCE -> "once";
        });
        json.addProperty("override", false);
        json.addProperty("length", animation.length());

        JsonObject animators = new JsonObject();
        for (Map.Entry<String, Map<String, List<BedrockAnimation.Keyframe>>> bone : animation.bones().entrySet()) {
            String groupUuid = boneUuids.get(bone.getKey());
            if (groupUuid == null) {
                // 动画引用了几何体里不存在的骨骼；Bedrock 端也是静默忽略
                continue;
            }
            JsonObject animator = new JsonObject();
            animator.addProperty("name", bone.getKey());
            animator.addProperty("type", "bone");
            JsonArray keyframes = new JsonArray();
            for (Map.Entry<String, List<BedrockAnimation.Keyframe>> channel : bone.getValue().entrySet()) {
                int index = 0;
                for (BedrockAnimation.Keyframe keyframe : channel.getValue()) {
                    keyframes.add(keyframe(animation.name(), bone.getKey(), channel.getKey(), index++, keyframe));
                }
            }
            animator.add("keyframes", keyframes);
            animators.add(groupUuid, animator);
        }
        json.add("animators", animators);
        return json;
    }

    private JsonObject keyframe(String animation, String bone, String channel, int index, BedrockAnimation.Keyframe keyframe) {
        // bbmodel 里骨骼的静态旋转已经换成 Blockbench 约定，关键帧必须用同一套换算，
        // 否则动画会绕 X/Y 反着转。与 Blockbench 的 Bedrock 动画导入器一致：
        // 旋转取 (-x, -y, z)，位置取 (-x, y, z)，缩放不受镜像影响。
        String[] value = keyframe.value();
        String x = value[0];
        String y = value[1];
        String z = value[2];
        switch (channel) {
            case "rotation" -> {
                x = negate(x);
                y = negate(y);
            }
            case "position" -> x = negate(x);
            default -> {
                // 缩放不受镜像影响
            }
        }

        JsonObject point = new JsonObject();
        point.addProperty("x", molang.normalize(x));
        point.addProperty("y", molang.normalize(y));
        point.addProperty("z", molang.normalize(z));
        JsonArray points = new JsonArray();
        points.add(point);

        JsonObject json = new JsonObject();
        json.addProperty("uuid", uuid("kf:" + animation + ":" + bone + ":" + channel + ":" + index));
        json.addProperty("channel", channel);
        json.add("data_points", points);
        json.addProperty("time", keyframe.time());
        json.addProperty("interpolation", switch (keyframe.interpolation()) {
            case "catmullrom" -> "catmullrom";
            case "step" -> "step";
            default -> "linear";
        });
        return json;
    }

    /** 取反：数字直接取反，Molang 表达式加括号取反。 */
    static String negate(String value) {
        String trimmed = value.trim();
        try {
            float number = Float.parseFloat(trimmed);
            return number == 0 ? "0" : stripTrailingZeros(-number);
        } catch (NumberFormatException e) {
            return trimmed.isEmpty() ? "0" : "-(" + trimmed + ")";
        }
    }

    // ---------------------------------------------------------------- 工具

    /** 由名字派生的确定性 uuid：同一输入多次转换得到完全相同的文件，便于增量判断。 */
    private String uuid(String key) {
        return UUID.nameUUIDFromBytes((modelName + "|" + key).getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static JsonArray vec(float x, float y, float z) {
        JsonArray array = new JsonArray();
        array.add(x == 0 ? 0f : x);
        array.add(y == 0 ? 0f : y);
        array.add(z == 0 ? 0f : z);
        return array;
    }

    private static JsonArray uv(float x1, float y1, float x2, float y2) {
        JsonArray array = new JsonArray();
        array.add(x1);
        array.add(y1);
        array.add(x2);
        array.add(y2);
        return array;
    }

    private static boolean isZero(float[] values) {
        for (float value : values) {
            if (value != 0) {
                return false;
            }
        }
        return true;
    }

    private static String sanitize(String name) {
        return name.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
    }

    private static String stripTrailingZeros(float value) {
        String text = Float.toString(value);
        return text.endsWith(".0") ? text.substring(0, text.length() - 2) : text;
    }
}
