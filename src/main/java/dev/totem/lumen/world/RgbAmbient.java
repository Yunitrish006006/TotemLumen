package dev.totem.lumen.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

/** Visual floor in an RGB dimension, independent of the gameplay spawn-light rule. */
public record RgbAmbient(int color, int percent) {
    public static final String DIRECTORY = "totem_lumen/rgb_ambient";
    public static final RgbAmbient NONE = new RgbAmbient(0xfff, 0);

    public RgbAmbient {
        if (color < 0 || color > 0xfff || percent < 0 || percent > 100)
            throw new IllegalArgumentException("Expected RGB444 color and brightness from 0 to 100 percent");
    }

    public static RgbAmbient fromJson(JsonElement root) {
        if (!root.isJsonObject()) throw new JsonParseException("Ambient rule must be an object");
        var object = root.getAsJsonObject();
        var color = object.get("color");
        if (color == null || !color.isJsonArray() || color.getAsJsonArray().size() != 3)
            throw new JsonParseException("color must have three channels");
        int packed = 0;
        for (var channel : color.getAsJsonArray()) packed = (packed << 4) | integer(channel, "color", 15);
        return new RgbAmbient(packed, integer(object.get("brightness_percent"), "brightness_percent", 100));
    }

    private static int integer(JsonElement element, String name, int maximum) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber())
            throw new JsonParseException(name + " must be an integer");
        try {
            int value = element.getAsBigDecimal().intValueExact();
            if (value >= 0 && value <= maximum) return value;
        } catch (NumberFormatException | ArithmeticException ignored) {
            // Report the expected range for both fractional and out-of-range values.
        }
        throw new JsonParseException(name + " must be an integer from 0 to " + maximum);
    }

    public JsonObject toJson() {
        var channels = new JsonArray();
        channels.add(color >> 8);
        channels.add((color >> 4) & 15);
        channels.add(color & 15);
        var object = new JsonObject();
        object.add("color", channels);
        object.addProperty("brightness_percent", percent);
        return object;
    }
}
