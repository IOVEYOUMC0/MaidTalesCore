package io.github.tlm.converter.convert;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.LinkOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 构建及导入共用模型、纹理和初始姿态，分别投影手办与无底座的换装图标。 */
public final class GarageKitIcons {
    public record Previews(byte[] garage, byte[] maid) {}

    private static final int SIZE = 64;
    private static final String FORMAT = "garage-kit-png-v3";
    private static final int MAX_MODEL = 16 * 1024 * 1024;
    private static final int MAX_TEXTURE_BYTES = 16 * 1024 * 1024;
    private static final int MAX_PIXELS = 16 * 1024 * 1024;
    private static final int MAX_DEPTH = 128;
    private static final float DEG = (float) (Math.PI / 180);
    private final BufferedImage image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
    private final float[] depth = new float[SIZE * SIZE];

    public static void main(String[] args) throws IOException {
        Path models = Path.of(args[0]), output = Files.createDirectories(Path.of(args[2]));
        Path menu = args.length > 3 ? Files.createDirectories(Path.of(args[3])) : null;
        Geometry base = new Geometry(Source.load(Path.of(args[1]), null));
        for (var item : JsonParser.parseString(Files.readString(models.resolve("tlm_models.json"))).getAsJsonArray()) {
            var entry = item.getAsJsonObject();
            if (!"maid".equals(entry.get("kind").getAsString())) continue;
            String key = entry.get("key").getAsString();
            var maid = projection(models.resolve(key + ".bbmodel"), entry, models.resolve("gecko").resolve(key + ".json"), models);
            Files.write(output.resolve(key + ".png"), maid.png(base));
            if (menu != null) Files.write(menu.resolve(key + ".png"), maid.png(null));
        }
    }

    /** 仅对来源字节和影响渲染的清单字段求摘要，缓存命中时不解码 PNG 或投影几何。 */
    public static String fingerprint(Path model, Path base, JsonObject entry, Path gecko, Path allowedRoot)
            throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            add(digest, FORMAT.getBytes(StandardCharsets.UTF_8));
            add(digest, bytes(base, MAX_MODEL));
            Source source = Source.load(model, java.util.Objects.requireNonNull(allowedRoot));
            add(digest, source.raw);
            for (var texture : source.external.values()) add(digest, texture);
            add(digest, sidecar(gecko));
            for (String field : new String[]{"render_entity_scale", "gecko", "hidden_bones", "bone_aliases"}) {
                add(digest, String.valueOf(entry.get(field)).getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        } catch (RuntimeException e) {
            throw new IOException("Invalid garage kit input: " + model, e);
        }
    }

    private static void add(MessageDigest digest, byte[] data) {
        digest.update(ByteBuffer.allocate(4).putInt(data.length).array());
        digest.update(data);
    }

    /** allowedRoot 是单模型安装根或当前整包根。底座使用随包内嵌贴图，Gecko 路径由调用方指定。 */
    public static byte[] renderPng(Path model, Path base, JsonObject entry, Path gecko, Path allowedRoot)
            throws IOException {
        try {
            return projection(model, entry, gecko, allowedRoot).png(new Geometry(Source.load(base, null)));
        } catch (RuntimeException | StackOverflowError e) {
            throw new IOException("Invalid garage kit input: " + model, e);
        }
    }

    public static Previews renderPreviews(Path model, Path base, JsonObject entry, Path gecko, Path allowedRoot)
            throws IOException {
        try {
            var pedestal = new Geometry(Source.load(base, null));
            var maid = projection(model, entry, gecko, allowedRoot);
            return new Previews(maid.png(pedestal), maid.png(null));
        } catch (RuntimeException | StackOverflowError e) {
            throw new IOException("Invalid garage kit input: " + model, e);
        }
    }

    private static Projection projection(Path model, JsonObject entry, Path gecko, Path allowedRoot) throws IOException {
        var geometry = new Geometry(Source.load(model, java.util.Objects.requireNonNull(allowedRoot)));
        return new Projection(geometry, scale(entry), GarageKitVisibility.hidden(entry, sidecar(gecko)));
    }

    private record Projection(Geometry maid, float scale, Set<String> hidden) {
        byte[] png(Geometry base) throws IOException {
            var out = new ByteArrayOutputStream();
            if (!ImageIO.write(render(base, maid, scale, hidden), "png", out)) {
                throw new IOException("Missing PNG encoder");
            }
            return out.toByteArray();
        }
    }

    private static float scale(JsonObject entry) {
        float scale = entry.has("render_entity_scale") ? entry.get("render_entity_scale").getAsFloat() : 0.75f;
        return Float.isFinite(scale) && scale > 0 ? Math.clamp(scale, 0.1f, 4f) : 0.75f;
    }

    private static byte[] sidecar(Path path) throws IOException {
        return path == null || Files.notExists(path, LinkOption.NOFOLLOW_LINKS) ? new byte[0] : bytes(path, MAX_MODEL);
    }

    private static byte[] bytes(Path file, int limit) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > limit) {
            throw new IOException("Missing or oversized preview asset: " + file);
        }
        // Jar 文件系统只允许 READ，磁盘文件则同时拒绝在打开时跟随符号链接。
        try (var stream = "jar".equals(file.getFileSystem().provider().getScheme())
                ? Files.newInputStream(file) : Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] data = stream.readNBytes(limit + 1);
            if (data.length > limit) throw new IOException("Oversized preview asset: " + file);
            return data;
        }
    }

    private static Path inside(Path root, Path file) throws IOException {
        Path normalized = file.toAbsolutePath().normalize();
        if (!normalized.startsWith(root.toAbsolutePath().normalize()) || !normalized.toRealPath().startsWith(root.toRealPath())) {
            throw new IOException("Preview asset outside model package: " + file);
        }
        return normalized;
    }

    private static String string(JsonObject node, String field) {
        var value = node.get(field);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    private record Source(byte[] raw, JsonObject model, Map<Integer, byte[]> external) {
        static Source load(Path file, Path root) throws IOException {
            if (root != null) file = inside(root, file);
            byte[] raw = bytes(file, MAX_MODEL);
            JsonObject model = JsonParser.parseString(new String(raw, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonArray textures = model.getAsJsonArray("textures");
            if (textures == null || textures.isEmpty() || textures.size() > 64) {
                throw new IOException("Invalid texture count in " + file);
            }
            Map<Integer, byte[]> external = new LinkedHashMap<>();
            int remaining = MAX_TEXTURE_BYTES;
            for (int i = 0; i < textures.size(); i++) {
                var node = textures.get(i).getAsJsonObject();
                String source = string(node, "source");
                if (source.startsWith("data:image/png;base64,") || source.startsWith("iVBORw0KGgo")) continue;
                if (root == null) throw new IOException("The garage kit base must embed its textures");
                String relative = string(node, "relative_path");
                if (relative.isBlank()) relative = string(node, "path");
                if (relative.isBlank()) relative = source.isBlank() ? string(node, "name") : source;
                relative = relative.replace('\\', '/');
                if (relative.startsWith("/") || relative.contains(":") || !relative.toLowerCase(Locale.ROOT).endsWith(".png")) {
                    throw new IOException("Expected a relative PNG path in " + file);
                }
                byte[] png = bytes(inside(root, file.resolveSibling(relative)), remaining);
                external.put(i, png);
                remaining -= png.length;
            }
            return new Source(raw, model, external);
        }
    }

    private record Texture(BufferedImage image, float uScale, float vScale) {
        static Texture read(JsonObject node, byte[] external, JsonObject size, int remaining) throws IOException {
            String src = string(node, "source");
            byte[] png = external == null ? Base64.getDecoder().decode(src.substring(src.indexOf(',') + 1)) : external;
            try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(png))) {
                var reader = ImageIO.getImageReadersByFormatName("png").next();
                try {
                    reader.setInput(stream, true, true);
                    int width = reader.getWidth(0), height = reader.getHeight(0);
                    if (width <= 0 || height <= 0 || width > 8192 || height > 8192 || (long) width * height > remaining) {
                        throw new IOException("Oversized garage kit texture");
                    }
                    return new Texture(reader.read(0), uvScale(node, size, "width", width),
                            uvScale(node, size, "height", height));
                } finally {
                    reader.dispose();
                }
            }
        }

        private static float uvScale(JsonObject node, JsonObject size, String axis, int pixels) {
            float extent = node.has("uv_" + axis) ? node.get("uv_" + axis).getAsFloat() : 0;
            if (!(extent > 0) && size != null && size.has(axis)) extent = size.get(axis).getAsFloat();
            return extent > 0 && Float.isFinite(extent) ? pixels / extent : 1f;
        }
    }

    private static final class Geometry {
        final Map<String, JsonObject> nodes = new HashMap<>();
        final Map<String, Texture> textures = new HashMap<>();
        final JsonArray roots;

        Geometry(Source source) throws IOException {
            JsonObject model = source.model;
            roots = model.getAsJsonArray("outliner");
            if (roots == null || roots.isEmpty()) throw new IOException("Missing model outliner");
            for (String field : new String[]{"groups", "elements"}) {
                if (!model.has(field)) continue;
                for (var node : model.getAsJsonArray(field)) {
                    JsonObject data = node.getAsJsonObject();
                    nodes.put(data.get("uuid").getAsString(), data);
                }
            }
            var entries = model.getAsJsonArray("textures");
            int remaining = MAX_PIXELS;
            for (int i = 0; i < entries.size(); i++) {
                var texture = entries.get(i).getAsJsonObject();
                Texture decoded = Texture.read(texture, source.external.get(i), model.getAsJsonObject("resolution"), remaining);
                remaining -= decoded.image.getWidth() * decoded.image.getHeight();
                textures.put(Integer.toString(i), decoded);
                for (String field : new String[]{"uuid", "id"}) {
                    String id = string(texture, field);
                    if (!id.isBlank()) textures.putIfAbsent(id, decoded);
                }
            }
        }
    }

    private static BufferedImage render(Geometry base, Geometry maid, float scale, Set<String> hidden) {
        // 预留一像素透明边界，避免高帽、翅膀或底座角落被物品图集截断。
        for (float zoom = 0.875f; zoom > 0.1f; zoom *= 0.92f) {
            var icon = new GarageKitIcons();
            icon.paint(base, maid, scale, hidden, zoom);
            if (!icon.touchesEdge()) return icon.image;
        }
        throw new IllegalArgumentException("Garage kit exceeds the preview bounds");
    }

    private boolean touchesEdge() {
        for (int i = 0; i < SIZE; i++) {
            if ((image.getRGB(i, 0) | image.getRGB(i, SIZE - 1)
                    | image.getRGB(0, i) | image.getRGB(SIZE - 1, i)) != 0) return true;
        }
        return false;
    }

    private void paint(Geometry base, Geometry maid, float scale, Set<String> hidden, float zoom) {
        Arrays.fill(depth, Float.NEGATIVE_INFINITY);
        Matrix4f view = new Matrix4f().translation(SIZE / 2f, SIZE / 2f, 0)
                .scale(SIZE / 16f * zoom, -SIZE / 16f * zoom, 1)
                .rotateX(22.5f * DEG).rotateY(202.5f * DEG).translate(0, -8, 0);
        if (base != null) draw(base, base.roots, view, Set.of());
        painted = false;
        draw(maid, maid.roots, view.translate(0, 1.70625f, 0).scale(scale * 0.5f), hidden);
        if (!painted) throw new IllegalArgumentException("No visible garage kit geometry");
    }

    private int visited;
    private boolean painted;

    private void draw(Geometry geometry, JsonArray children, Matrix4f parent, Set<String> hidden) {
        draw(geometry, children, parent, hidden, 0);
    }

    private void draw(Geometry geometry, JsonArray children, Matrix4f parent, Set<String> hidden, int level) {
        if (level > MAX_DEPTH) throw new IllegalArgumentException("Garage kit hierarchy too deep");
        for (var child : children) {
            if (++visited > 32768) throw new IllegalArgumentException("Garage kit hierarchy too large");
            var tree = child.isJsonObject() ? child.getAsJsonObject() : null;
            String id = tree != null ? string(tree, "uuid") : child.getAsString();
            var node = geometry.nodes.getOrDefault(id, tree);
            if (node == null || (node.has("visibility") && !node.get("visibility").getAsBoolean())
                    || (node.has("export") && !node.get("export").getAsBoolean())) continue;
            var descendants = tree != null && tree.has("children") ? tree.getAsJsonArray("children")
                    : node.getAsJsonArray("children");
            if (descendants != null && hidden.contains(string(node, "name").toLowerCase(Locale.ROOT))) continue;
            Matrix4f local = parent;
            if (node.has("rotation")) {
                Vector3f pivot = node.has("origin") ? vector(node, "origin") : new Vector3f();
                Vector3f r = vector(node, "rotation").mul(DEG);
                local = new Matrix4f(parent).translate(pivot).rotateZYX(r.z, r.y, r.x).translate(pivot.negate());
            }
            if (descendants != null) draw(geometry, descendants, local, hidden, level + 1);
            else if (node.has("from") && node.has("to") && node.has("faces")) cube(geometry, node, local);
        }
    }

    private static Vector3f vector(JsonObject node, String field) {
        var v = node.getAsJsonArray(field);
        return new Vector3f(v.get(0).getAsFloat(), v.get(1).getAsFloat(), v.get(2).getAsFloat());
    }

    private void cube(Geometry geometry, JsonObject cube, Matrix4f model) {
        float pad = cube.has("inflate") ? cube.get("inflate").getAsFloat() : 0;
        Vector3f lo = vector(cube, "from").sub(pad, pad, pad);
        Vector3f hi = vector(cube, "to").add(pad, pad, pad);
        Vector3f[] points = new Vector3f[8];
        for (int i = 0; i < points.length; i++) {
            points[i] = model.transformPosition(new Vector3f((i & 1) == 0 ? lo.x : hi.x,
                    (i & 2) == 0 ? lo.y : hi.y, (i & 4) == 0 ? lo.z : hi.z));
        }
        // 三个顶点分别对应每一面的左上、右上和左下角。
        var faces = cube.getAsJsonObject("faces");
        face(geometry, faces, "north", points[3], points[2], points[1], 1f);
        face(geometry, faces, "south", points[6], points[7], points[4], 0.9f);
        face(geometry, faces, "east", points[7], points[3], points[5], 0.85f);
        face(geometry, faces, "west", points[2], points[6], points[0], 0.85f);
        face(geometry, faces, "up", points[2], points[3], points[6], 1f);
        face(geometry, faces, "down", points[4], points[5], points[0], 0.7f);
    }

    private void face(Geometry g, JsonObject faces, String side, Vector3f p, Vector3f q, Vector3f r, float shade) {
        JsonObject face = faces.getAsJsonObject(side);
        if (face == null || !face.has("texture") || face.get("texture").isJsonNull()) return;
        String key = face.get("texture").getAsString();
        Texture texture = g.textures.get(key.startsWith("#") ? key.substring(1) : key);
        if (texture == null || !face.has("uv")) return;
        Vector3f a = new Vector3f(q).sub(p), b = new Vector3f(r).sub(p);
        float area = a.x * b.y - a.y * b.x;
        if (area < 0.00001f) return;
        var uv = face.getAsJsonArray("uv");
        float u = uv.get(0).getAsFloat(), v = uv.get(1).getAsFloat();
        float du = uv.get(2).getAsFloat() - u, dv = uv.get(3).getAsFloat() - v;
        int turn = face.has("rotation") ? Math.floorMod(face.get("rotation").getAsInt() / 90, 4) : 0;
        int x0 = Math.max(0, (int) (p.x + Math.min(0, a.x) + Math.min(0, b.x)));
        int y0 = Math.max(0, (int) (p.y + Math.min(0, a.y) + Math.min(0, b.y)));
        float x1 = Math.min(SIZE, p.x + Math.max(0, a.x) + Math.max(0, b.x));
        float y1 = Math.min(SIZE, p.y + Math.max(0, a.y) + Math.max(0, b.y));
        for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
            float dx = x + 0.5f - p.x, dy = y + 0.5f - p.y;
            float s = (dx * b.y - dy * b.x) / area, t = (dy * a.x - dx * a.y) / area;
            if (s < 0 || t < 0 || s > 1 || t > 1) continue;
            float z = p.z + s * a.z + t * b.z;
            if (z < depth[y * SIZE + x]) continue;
            for (int i = 0; i < turn; i++) {
                float prev = s;
                s = t;
                t = 1 - prev;
            }
            int tx = Math.clamp((int) ((u + s * du) * texture.uScale), 0, texture.image.getWidth() - 1);
            int ty = Math.clamp((int) ((v + t * dv) * texture.vScale), 0, texture.image.getHeight() - 1);
            int argb = texture.image.getRGB(tx, ty);
            if ((argb >>> 24) < 128) continue;
            painted = true;
            depth[y * SIZE + x] = z;
            image.setRGB(x, y, 0xff000000 | (int) ((argb >> 16 & 255) * shade) << 16
                    | (int) ((argb >> 8 & 255) * shade) << 8 | (int) ((argb & 255) * shade));
        }
    }
}
