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

import androidx.annotation.NonNull;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import io.github.muntashirakon.adb.AdbConnection;
import io.github.muntashirakon.adb.AdbPairingRequiredException;
import io.github.muntashirakon.adb.AdbStream;

public class AdbShellProvider implements IShellProvider {
    private final AdbConnection mAdbConnection;

    public AdbShellProvider(@NonNull AdbConnection adbConnection) {
        this.mAdbConnection = adbConnection;
    }

    @Override
    public String exec(String command) throws IOException {
        AdbStream stream = null;
        try {
            stream = mAdbConnection.open("shell:" + command);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            InputStream is = stream.openInputStream();
            byte[] buffer = new byte[4096];
            while (true) {
                int read;
                try {
                    read = is.read(buffer);
                } catch (IOException e) {
                    if (stream.isClosed()) {
                        break;
                    }
                    throw e;
                }
                if (read == -1) {
                    break;
                }
                output.write(buffer, 0, read);
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8).trim();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while executing ADB shell command", e);
        } catch (AdbPairingRequiredException e) {
            throw new IOException("ADB pairing is required before opening a shell stream", e);
        } finally {
            if (stream != null) {
                try {
                    stream.close();
                } catch (IOException ignored) {
                }
            }
        }
    }
}
