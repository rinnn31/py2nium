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

import android.os.Environment;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;

import io.py2nium.server.core.UiAutomatorWrapper;

/* UiAutomation.executeShellCommand() uses Runtime.exec to execute command,
 * it doesn't support quoting or escaping arguments. So we write the command
 * to a unique temporary script file and run it with a single shell invocation.
 */
public class ShellRunner {
    private static final AtomicLong SCRIPT_COUNTER = new AtomicLong(0);

    public static String exec(String command) {
        File tempDir = new File(Environment.getExternalStorageDirectory(), "py2temp");
        if (!tempDir.exists()) {
            tempDir.mkdirs();
        }
        File scriptFile = new File(tempDir, "shell_" + System.currentTimeMillis() + "_" + SCRIPT_COUNTER.incrementAndGet() + ".sh");
        try {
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
            scriptFile.delete();
        }
    }
}
