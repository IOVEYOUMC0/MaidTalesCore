package io.github.tlm.converter.convert;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class BackpackModelConverterTest {
    private static final Path SOURCE = Path.of("../plugin/backpack_models");
    private static final Set<String> FLAP = Set.of("north", "south", "east", "west", "up");
    private static final Set<String> POCKET = Set.of("north", "south", "east", "up");

    @Test
    void preservesPaintAndPivotsOnBothSides(@TempDir Path output) throws Exception {
        BackpackModelConverter.main(new String[]{SOURCE.toString(), output.toString()});
        check(output, "small", 2, Map.of("body#1", Set.of("north", "south", "up")));
        check(output, "middle", 8, Map.of("body#3", POCKET, "body#5", POCKET, "body#6", FLAP));
        check(output, "big", 6, Map.of("body#5", FLAP));
        check(output, "crafting_table", 24, Map.of());
        check(output, "ender_chest", 18, Map.of());
        check(output, "furnace", 29, Map.of());
        check(output, "tank", 26, Map.of());
    }

    @Test
    void furnaceFlameFramesShareTheirParentPivot(@TempDir Path output) throws Exception {
        BackpackModelConverter.main(new String[]{SOURCE.toString(), output.toString()});
        JsonObject model = JsonParser.parseString(Files.readString(output.resolve("tlm_backpack_furnace.bbmodel")))
                .getAsJsonObject();
        var pivots = new HashMap<String, JsonArray>();
        for (var entry : model.getAsJsonArray("groups")) {
            var group = entry.getAsJsonObject();
            pivots.put(group.get("name").getAsString(), group.getAsJsonArray("origin"));
        }
        var parent = pivots.get("A");
        assertNotNull(parent);
        for (int frame = 1; frame <= 5; frame++) {
            assertEquals(parent, pivots.get(Integer.toString(frame)), "fire frame " + frame);
        }
    }

    private static void check(Path output, String name, int originalCount, Map<String, Set<String>> painted)
            throws Exception {
        Path file = output.resolve("tlm_backpack_" + name + ".bbmodel");
        JsonObject model = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        var parents = new HashMap<String, JsonArray>();
        collectParents(model.getAsJsonArray("outliner"), parents);
        var cubes = new HashMap<String, JsonObject>();
        for (var element : model.getAsJsonArray("elements")) {
            JsonObject cube = element.getAsJsonObject();
            assertNull(cubes.put(cube.get("name").getAsString(), cube));
            assertTrue(parents.containsKey(cube.get("uuid").getAsString()), name);
        }
        assertEquals(originalCount + painted.values().stream().mapToInt(Set::size).sum(), cubes.size(), name);
        assertEquals(cubes.size(), parents.size(), name);
        painted.forEach((part, sides) -> {
            JsonObject shell = cubes.get(part);
            for (String side : sides) {
                JsonObject plane = cubes.get(part + "_inside_" + side);
                assertNotNull(plane, name + " " + part + " " + side);
                assertSame(parents.get(shell.get("uuid").getAsString()), parents.get(plane.get("uuid").getAsString()));
                assertEquals(shell.get("origin"), plane.get("origin"));
                assertFalse(plane.has("inflate"));
                checkPlane(shell, plane, side);
            }
        });
    }

    private static void checkPlane(JsonObject shell, JsonObject plane, String side) {
        String inward = Map.of("up", "down", "north", "south", "south", "north",
                "east", "west", "west", "east").get(side);
        JsonObject faces = plane.getAsJsonObject("faces");
        assertEquals(6, faces.size());
        assertEquals(1, faces.entrySet().stream().filter(e -> e.getValue().getAsJsonObject().has("texture")).count());
        var front = shell.getAsJsonObject("faces").getAsJsonObject(side);
        var back = faces.getAsJsonObject(inward);
        assertEquals(front.get("texture"), back.get("texture"));
        var uv = front.getAsJsonArray("uv");
        int[] corners = side.equals("up") ? new int[]{0, 3, 2, 1} : new int[]{2, 1, 0, 3};
        for (int i = 0; i < 4; i++) assertEquals(uv.get(corners[i]), back.getAsJsonArray("uv").get(i));

        double inflate = shell.get("inflate").getAsDouble();
        for (int axis = 0; axis < 3; axis++) {
            double min = shell.getAsJsonArray("from").get(axis).getAsDouble() - inflate;
            double max = shell.getAsJsonArray("to").get(axis).getAsDouble() + inflate;
            if (side.equals(new String[]{"east", "up", "south"}[axis])) min = max;
            if (side.equals(new String[]{"west", "down", "north"}[axis])) max = min;
            assertEquals(min, plane.getAsJsonArray("from").get(axis).getAsDouble(), 0.00001);
            assertEquals(max, plane.getAsJsonArray("to").get(axis).getAsDouble(), 0.00001);
        }
    }

    private static void collectParents(JsonArray children, Map<String, JsonArray> parents) {
        for (var child : children) {
            if (child.isJsonObject()) collectParents(child.getAsJsonObject().getAsJsonArray("children"), parents);
            else assertNull(parents.put(child.getAsString(), children));
        }
    }
}
