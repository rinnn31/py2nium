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


package io.py2nium.server.gui.core;

import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

public class RuntimeShellProvider implements IShellProvider {
    private static final long WAIT_TIMEOUT_SECONDS = 10L;

    private final String mShellBinary;

    public RuntimeShellProvider() {
        this("/system/bin/sh");
    }

    public RuntimeShellProvider(String customShellBinary) {
        mShellBinary = customShellBinary;
    }

    @Override
    public String exec(String command) throws IOException {
        Process process = null;
        try {
            process = new ProcessBuilder(mShellBinary)
                    .redirectErrorStream(true)
                    .start();

            try (OutputStream os = process.getOutputStream()) {
                os.write(command.getBytes(StandardCharsets.UTF_8));
                os.write('\n');
                os.write("exit\n".getBytes(StandardCharsets.UTF_8));
                os.flush();
            }

            ByteArrayOutputStream outputBytes = new ByteArrayOutputStream();
            try (InputStream is = process.getInputStream()) {
                byte[] buffer = new byte[4096];
                int read;
                while ((read = is.read(buffer)) != -1) {
                    outputBytes.write(buffer, 0, read);
                }
            }

            int exitCode;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                boolean finished = process.waitFor(WAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                if (!finished) {
                    process.destroyForcibly();
                    throw new IOException("Root shell command timed out after " + WAIT_TIMEOUT_SECONDS + "s");
                }
                exitCode = process.exitValue();
            } else {
                exitCode = process.waitFor();
            }

            String output = new String(outputBytes.toByteArray(), StandardCharsets.UTF_8).trim();
            if (exitCode != 0) {
                throw new IOException("Root shell exited with code " + exitCode
                        + (output.isEmpty() ? "" : ": " + output));
            }
            return output;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting for root shell command", e);
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }
}
