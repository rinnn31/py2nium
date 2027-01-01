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

import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;

import io.py2nium.server.core.UiAutomatorWrapper;

/* UiAutomation.executeShellCommand() uses Runtime.exec to execute command,
 * it doesn't support quoting or escaping arguments. So we write the command
 * to a unique temporary script file and run it with a single shell invocation.
 */
public class ShellRunner {
    public static String exec(String command) {
        File scriptFile = null;
        try {
            // Scoped storage permits the app's own external cache without a storage grant.
            File tempDir = UiAutomatorWrapper.getAppContext().getExternalCacheDir();
            if (tempDir == null) {
                throw new IOException("External cache is unavailable for the shell script");
            }
            scriptFile = File.createTempFile("py2nium-shell-", ".sh", tempDir);
            try (OutputStreamWriter writer = new OutputStreamWriter(new FileOutputStream(scriptFile), StandardCharsets.UTF_8)) {
                writer.write(command);
                writer.write('\n');
            }
            try (ParcelFileDescriptor pfd = UiAutomatorWrapper.getUiAutomation()
                    .executeShellCommand("sh " + scriptFile.getAbsolutePath())) {
                if (pfd == null) {
                    return "";
                }
                try (InputStream is = new ParcelFileDescriptor.AutoCloseInputStream(pfd)) {
                    byte[] bytes = StringUtils.inputStreamToByteArray(is);
                    return new String(bytes, StandardCharsets.UTF_8);
                }
            }
        } catch (IOException e) {
            Logger.e(ShellRunner.class, "Failed to execute shell command", e);
            throw new RuntimeException(e);
        } finally {
            if (scriptFile != null) {
                scriptFile.delete();
            }
        }
    }
}
