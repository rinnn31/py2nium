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

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import io.py2nium.server.common.exceptions.InvalidInputException;
import io.py2nium.server.model.api.InstallModel;

public class ApkInstaller {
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
            for (File apk : files) {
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

    private static void addInstallFlags(StringBuilder out, InstallModel installInfo) {
        if (Boolean.TRUE.equals(installInfo.reinstall)) {
            out.append("-r ");
        }
        if (Boolean.TRUE.equals(installInfo.allowDowngrade)) {
            out.append("-d ");
        }
        if (Boolean.TRUE.equals(installInfo.grantPermissions)) {
            out.append("-g ");
        }
        if (installInfo.userId != null) {
            out.append("--user ").append(installInfo.userId).append(" ");
        }
    }
}
