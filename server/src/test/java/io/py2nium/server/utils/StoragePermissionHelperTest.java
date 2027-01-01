package io.py2nium.server.utils;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class StoragePermissionHelperTest {
    private static final String PKG = "io.py2nium.server";

    @Test
    public void grantsLegacyReadWriteBeforeApi30() {
        List<String> commands = StoragePermissionHelper.buildGrantCommands(PKG, 29);
        assertEquals(
                Arrays.asList(
                        "pm grant io.py2nium.server android.permission.READ_EXTERNAL_STORAGE",
                        "pm grant io.py2nium.server android.permission.WRITE_EXTERNAL_STORAGE"
                ),
                commands
        );
    }

    @Test
    public void grantsManageExternalStorageAndLegacyReadWriteOnApi30To32() {
        for (int sdk : new int[]{30, 31, 32}) {
            List<String> commands = StoragePermissionHelper.buildGrantCommands(PKG, sdk);
            assertEquals(
                    Arrays.asList(
                            "appops set io.py2nium.server MANAGE_EXTERNAL_STORAGE allow",
                            "pm grant io.py2nium.server android.permission.READ_EXTERNAL_STORAGE",
                            "pm grant io.py2nium.server android.permission.WRITE_EXTERNAL_STORAGE"
                    ),
                    commands
            );
        }
    }

    @Test
    public void grantsManageExternalStorageAndReadMediaImagesOnApi33Plus() {
        List<String> commands = StoragePermissionHelper.buildGrantCommands(PKG, 33);
        assertEquals(
                Arrays.asList(
                        "appops set io.py2nium.server MANAGE_EXTERNAL_STORAGE allow",
                        "pm grant io.py2nium.server android.permission.READ_MEDIA_IMAGES"
                ),
                commands
        );
    }
}
