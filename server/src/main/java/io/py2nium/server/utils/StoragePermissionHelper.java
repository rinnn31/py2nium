/*
 * Apache 2.0 License
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.py2nium.server.utils;

import android.app.UiAutomation;
import android.os.Build;
import android.os.ParcelFileDescriptor;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import io.py2nium.server.core.UiAutomatorWrapper;

/**
 * Grants external storage permissions to the server package via UiAutomation shell
 * so file-based APIs (e.g. template matching and screenshot saving on /sdcard) work
 * under Android Scoped Storage without manual user intervention.
 */
public final class StoragePermissionHelper {
    private StoragePermissionHelper() {
    }

    public static void ensureStoragePermissions() {
        String packageName = UiAutomatorWrapper.getAppContext().getPackageName();
        UiAutomation uiAutomation = UiAutomatorWrapper.getUiAutomation();
        List<String> commands = buildGrantCommands(packageName, Build.VERSION.SDK_INT);

        for (String command : commands) {
            executeQuietly(uiAutomation, command);
        }
    }

    static List<String> buildGrantCommands(String packageName, int sdkInt) {
        List<String> commands = new ArrayList<>();
        if (sdkInt >= 30) {
            commands.add("appops set " + packageName + " MANAGE_EXTERNAL_STORAGE allow");
        }
        if (sdkInt <= 32) {
            commands.add("pm grant " + packageName + " android.permission.READ_EXTERNAL_STORAGE");
            commands.add("pm grant " + packageName + " android.permission.WRITE_EXTERNAL_STORAGE");
        } else {
            commands.add("pm grant " + packageName + " android.permission.READ_MEDIA_IMAGES");
        }
        return commands;
    }

    private static void executeQuietly(UiAutomation uiAutomation, String command) {
        try (ParcelFileDescriptor pfd = uiAutomation.executeShellCommand(command)) {
            if (pfd == null) {
                return;
            }
            try (InputStream is = new ParcelFileDescriptor.AutoCloseInputStream(pfd)) {
                byte[] buffer = new byte[512];
                while (is.read(buffer) != -1) {
                    // Drain output so the shell command completes before returning.
                }
            }
        } catch (IOException | SecurityException e) {
            Logger.w(StoragePermissionHelper.class, "Failed to run storage grant command: " + command + " (" + e.getMessage() + ")");
        }
    }
}
