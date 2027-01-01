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


package io.py2nium.server.gui.utils;

import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

public class Common {
    private static final String[] SU_BINARY_PATHS = {"/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su"};
    private static final int MAX_PING_RESPONSE_BYTES = 4096;

    public static String findSuBinary() {
        String suPath = null;
        Process process = null;
        BufferedReader reader = null;
        try {
            process = Runtime.getRuntime().exec(new String[]{"/system/bin/which", "su"});
            reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            String line = reader.readLine();
            if (line != null && line.length() > 0) {
                suPath = line;
            }
        } catch (IOException e) {
            e.printStackTrace();
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (IOException ignored) {
                }
            }
            if (process != null) {
                try {
                    process.getErrorStream().close();
                } catch (IOException ignored) {
                }
                try {
                    process.getOutputStream().close();
                } catch (IOException ignored) {
                }
                process.destroy();
            }
        }

        if (suPath == null) {
            for (String path : SU_BINARY_PATHS) {
                if (isBinaryExist(path)) {
                    suPath = path;
                    break;
                }
            }
        }

        return suPath;
    }

    /** Detect a visible executable su without starting a process or requesting root. */
    public static boolean hasSuBinary() {
        for (String path : SU_BINARY_PATHS) {
            if (isExecutableFile(new File(path))) {
                return true;
            }
        }
        String path;
        try {
            path = System.getenv("PATH");
        } catch (SecurityException ignored) {
            return false;
        }
        if (path != null) {
            for (String entry : path.split(File.pathSeparator)) {
                File directory = new File(entry);
                if (directory.isAbsolute() && isExecutableFile(new File(directory, "su"))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isExecutableFile(File file) {
        try {
            return file.isFile() && file.canExecute();
        } catch (SecurityException ignored) {
            return false;
        }
    }

    public static boolean isBinaryExist(String path) {
        File file = new File(path);
        return file.exists() && file.canExecute();
    }

    public static boolean isRunningUnderTest() {
        try {
            Class.forName("androidx.test.runner.AndroidJUnitRunner");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    public static int parsePort(@Nullable String value, int defaultPort) {
        if (value == null) {
            return defaultPort;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return defaultPort;
        }
        try {
            int parsed = Integer.parseInt(trimmed);
            if (parsed >= 1 && parsed <= 65535) {
                return parsed;
            }
        } catch (NumberFormatException ignored) {
        }
        return defaultPort;
    }

    public static boolean pingServer(String host, int port, int timeoutMs) {
        if (host == null || host.isEmpty() || port < 1 || port > 65535) {
            return false;
        }
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            socket.setSoTimeout(timeoutMs);

            String request = "GET /py2nium/ping HTTP/1.1\r\n"
                    + "Host: " + host + "\r\n"
                    + "Connection: close\r\n\r\n";
            OutputStream os = socket.getOutputStream();
            os.write(request.getBytes(StandardCharsets.US_ASCII));
            os.flush();

            InputStream is = socket.getInputStream();
            ByteArrayOutputStream response = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int total = 0;
            int read;
            while (total < MAX_PING_RESPONSE_BYTES && (read = is.read(buffer)) != -1) {
                int toWrite = Math.min(read, MAX_PING_RESPONSE_BYTES - total);
                response.write(buffer, 0, toWrite);
                total += toWrite;
            }

            String text = new String(response.toByteArray(), StandardCharsets.US_ASCII);
            int headerEnd = text.indexOf("\r\n\r\n");
            if (headerEnd < 0) {
                return false;
            }
            int firstLineEnd = text.indexOf("\r\n");
            String statusLine = firstLineEnd > 0 ? text.substring(0, firstLineEnd) : text.substring(0, headerEnd);
            String body = text.substring(headerEnd + 4);
            return statusLine.startsWith("HTTP/1.") && statusLine.contains(" 200") && body.contains("pong");
        } catch (IOException e) {
            return false;
        }
    }
}
