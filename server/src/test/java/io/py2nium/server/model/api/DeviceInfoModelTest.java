package io.py2nium.server.model.api;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import org.junit.Test;

import io.py2nium.server.utils.ModelConverter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class DeviceInfoModelTest {
    @Test
    public void rootedIsAlwaysSerializedAsABoolean() {
        DeviceInfoModel info = new DeviceInfoModel();
        assertRooted(info, false);
        info.rooted = true;
        assertRooted(info, true);
    }

    private static void assertRooted(DeviceInfoModel info, boolean expected) {
        JsonObject json = JsonParser.parseString(ModelConverter.toJson(info)).getAsJsonObject();
        assertTrue(json.has("rooted"));
        JsonPrimitive rooted = json.getAsJsonPrimitive("rooted");
        assertTrue(rooted.isBoolean());
        assertEquals(expected, rooted.getAsBoolean());
    }
}
