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

import android.os.Build;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import io.py2nium.server.common.exceptions.InvalidInputException;
import io.py2nium.server.model.api.InstallModel;

public class ApkInstaller {
    private static final Pattern ABI_SPLIT_NAME_PATTERN = Pattern.compile(
            "(?i)(?:^|[._-])config[._-](arm64[-_]v8a|armeabi[-_]v7a|x86[-_]64|armeabi|x86|mips64|mips)(?:$|[._-])"
    );

    public static void installApk(InstallModel installInfo) throws IOException {
        File apkFile = new File(installInfo.apkPath);
        if (!apkFile.exists() || !apkFile.isFile()) {
            throw new InvalidInputException("Apk file does not exist: " + installInfo.apkPath);
        }
        StringBuilder command = new StringBuilder("pm install ");
        addInstallFlags(command, installInfo);
        command.append("\"").append(installInfo.apkPath).append("\"");

        String result = ShellRunner.exec(command.toString());
        if (!result.toLowerCase().contains("success")) {
            throw new IOException("Failed to install APK: " + result);
        }
    }

    public static void installXApk(InstallModel installInfo) throws IOException {
        File xapkFile = new File(installInfo.apkPath);
        if (!xapkFile.exists() || !xapkFile.isFile()) {
            throw new InvalidInputException("XApk file does not exist: " + installInfo.apkPath);
        }

        File parentDir = xapkFile.getParentFile();
        if (parentDir == null) {
            throw new InvalidInputException("Cannot resolve parent directory for: " + installInfo.apkPath);
        }
        File extractDir = new File(parentDir, ".xapk_tmp_" + System.currentTimeMillis() + "_" + xapkFile.getName());
        if (!extractDir.exists() && !extractDir.mkdirs()) {
            throw new IOException("Failed to create temp extract directory: " + extractDir);
        }

        try {
            extractXApk(xapkFile, extractDir);

            StringBuilder command = new StringBuilder("pm install-multiple ");
            addInstallFlags(command, installInfo);

            File[] files = extractDir.listFiles((dir, name) -> name.toLowerCase().endsWith(".apk"));
            if (files == null || files.length == 0) {
                throw new IOException("No APK files found in the extracted XApk.");
            }
            List<File> apksToInstall = selectApksForAbis(files, Build.SUPPORTED_ABIS);
            for (File apk : apksToInstall) {
                command.append("\"").append(apk.getAbsolutePath()).append("\" ");
            }

            String result = ShellRunner.exec(command.toString());
            if (!result.toLowerCase().contains("success")) {
                throw new IOException("Failed to install XApk: " + result);
            }

            // Check android obb files
            File obbDir = new File(extractDir, "Android");
            if (obbDir.exists() && obbDir.isDirectory()) {
                String cpObbResult = ShellRunner.exec("cp -r \"" + obbDir.getAbsolutePath() + "/.\" \"/sdcard/Android/\"");
                Logger.d(ApkInstaller.class, "Copy OBB result: " + cpObbResult);
            }
        } finally {
            deleteRecursively(extractDir);
        }
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        if (!file.delete()) {
            Logger.w(ApkInstaller.class, "Failed to delete temp file: " + file.getAbsolutePath());
        }
    }

    private static void extractXApk(File xapkFile, File extractDir) throws IOException {
        byte[] buffer = new byte[8192];
        String baseCanonical = extractDir.getCanonicalPath();
        String basePrefix = baseCanonical + File.separator;

        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(xapkFile)))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                try {
                    String fileName = entry.getName();
                    File newFile = new File(extractDir, fileName);
                    String newFileCanonical = newFile.getCanonicalPath();
                    if (!newFileCanonical.startsWith(basePrefix) && !newFileCanonical.equals(baseCanonical)) {
                        throw new IOException("Blocked zip entry outside target directory: " + fileName);
                    }
                    if (entry.isDirectory()) {
                        if (!newFile.exists() && !newFile.mkdirs()) {
                            throw new IOException("Failed to create directory: " + newFile);
                        }
                    } else {
                        File parent = newFile.getParentFile();
                        if (parent != null && !parent.exists() && !parent.mkdirs()) {
                            throw new IOException("Failed to create directory: " + parent);
                        }

                        try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(newFile), 8192)) {
                            int len;
                            while ((len = zis.read(buffer)) > 0) {
                                bos.write(buffer, 0, len);
                            }
                        }
                    }
                } finally {
                    zis.closeEntry();
                }
            }
        }
    }

    static List<File> selectApksForAbis(File[] apkFiles, String[] supportedAbis) throws IOException {
        Map<File, String> abiPerApk = new LinkedHashMap<>();
        Set<String> availableAbis = new LinkedHashSet<>();

        for (File apk : apkFiles) {
            String abi = detectSingleAbi(apk);
            abiPerApk.put(apk, abi);
            if (abi != null) {
                availableAbis.add(abi);
            }
        }

        if (availableAbis.isEmpty()) {
            return new ArrayList<>(Arrays.asList(apkFiles));
        }

        String selectedAbi = null;
        if (supportedAbis != null) {
            for (String candidate : supportedAbis) {
                String normalized = normalizeAbi(candidate);
                if (availableAbis.contains(normalized)) {
                    selectedAbi = normalized;
                    break;
                }
            }
        }

        if (selectedAbi == null) {
            throw new IOException("No compatible ABI APK found. Available ABIs: " + availableAbis
                    + ", device supported ABIs: " + Arrays.toString(supportedAbis));
        }

        List<File> selected = new ArrayList<>();
        for (Map.Entry<File, String> entry : abiPerApk.entrySet()) {
            String apkAbi = entry.getValue();
            if (apkAbi == null || selectedAbi.equals(apkAbi)) {
                selected.add(entry.getKey());
            }
        }
        return selected;
    }

    private static String detectSingleAbi(File apkFile) {
        Set<String> abis = new LinkedHashSet<>();
        try (ZipFile zipFile = new ZipFile(apkFile)) {
            Enumeration<? extends ZipEntry> entries = zipFile.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (name.startsWith("lib/") && !entry.isDirectory()) {
                    int nextSlash = name.indexOf('/', 4);
                    if (nextSlash > 4) {
                        abis.add(normalizeAbi(name.substring(4, nextSlash)));
                    }
                }
            }
        } catch (IOException ignored) {
            // Fall back to filename pattern below if APK cannot be read as a zip.
        }

        if (abis.size() == 1) {
            return abis.iterator().next();
        }
        if (abis.size() > 1) {
            return null;
        }
        return detectAbiFromFileName(apkFile.getName());
    }

    private static String detectAbiFromFileName(String fileName) {
        if (fileName == null) {
            return null;
        }
        String baseName = fileName.toLowerCase(Locale.US);
        if (baseName.endsWith(".apk")) {
            baseName = baseName.substring(0, baseName.length() - 4);
        }
        Matcher matcher = ABI_SPLIT_NAME_PATTERN.matcher(baseName);
        if (matcher.find()) {
            return normalizeAbi(matcher.group(1));
        }
        return null;
    }

    private static String normalizeAbi(String rawAbi) {
        if (rawAbi == null) {
            return null;
        }
        String lower = rawAbi.trim().toLowerCase(Locale.US);
        switch (lower) {
            case "arm64_v8a":
            case "arm64-v8a":
                return "arm64-v8a";
            case "armeabi_v7a":
            case "armeabi-v7a":
                return "armeabi-v7a";
            case "x86-64":
            case "x86_64":
                return "x86_64";
            default:
                return lower;
        }
    }

    private static void addInstallFlags(StringBuilder out, InstallModel installInfo) {
        if (installInfo.flags != null) {
            String trimmedFlags = installInfo.flags.trim();
            if (!trimmedFlags.isEmpty()) {
                out.append(trimmedFlags).append(" ");
            }
        }
    }
}
