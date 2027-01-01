/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.py2nium.server.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class ApkInstallerTest {
    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private File createFakeApk(String fileName, String... entryNames) throws IOException {
        File file = tempFolder.newFile(fileName);
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(file))) {
            if (entryNames.length == 0) {
                zos.putNextEntry(new ZipEntry("AndroidManifest.xml"));
                zos.closeEntry();
            } else {
                for (String entryName : entryNames) {
                    zos.putNextEntry(new ZipEntry(entryName));
                    zos.closeEntry();
                }
            }
        }
        return file;
    }

    @Test
    public void selectsHighestPriorityMatchingAbiAndKeepsNonAbiSplits() throws IOException {
        File base = createFakeApk("com.example.app.apk", "AndroidManifest.xml", "classes.dex");
        File density = createFakeApk("config.xxhdpi.apk", "AndroidManifest.xml", "resources.arsc");
        File arm64 = createFakeApk("config.arm64_v8a.apk", "AndroidManifest.xml", "lib/arm64-v8a/libfoo.so");
        File armv7 = createFakeApk("config.armeabi_v7a.apk", "AndroidManifest.xml", "lib/armeabi-v7a/libfoo.so");
        File x86 = createFakeApk("config.x86.apk", "AndroidManifest.xml", "lib/x86/libfoo.so");

        List<File> selected = ApkInstaller.selectApksForAbis(
                new File[]{base, density, arm64, armv7, x86},
                new String[]{"arm64-v8a", "armeabi-v7a", "armeabi"}
        );

        assertEquals(Arrays.asList(base, density, arm64), selected);
    }

    @Test
    public void keepsMultipleFeatureSplitsForSelectedAbi() throws IOException {
        File base = createFakeApk("base.apk", "AndroidManifest.xml");
        File baseArm64 = createFakeApk("config.arm64_v8a.apk", "lib/arm64-v8a/libbase.so");
        File baseArmv7 = createFakeApk("config.armeabi_v7a.apk", "lib/armeabi-v7a/libbase.so");
        File feature = createFakeApk("feature_video.apk", "AndroidManifest.xml");
        File featureArm64 = createFakeApk("feature_video.config.arm64_v8a.apk", "lib/arm64-v8a/libvideo.so");
        File featureArmv7 = createFakeApk("feature_video.config.armeabi_v7a.apk", "lib/armeabi-v7a/libvideo.so");

        List<File> selected = ApkInstaller.selectApksForAbis(
                new File[]{base, baseArm64, baseArmv7, feature, featureArm64, featureArmv7},
                new String[]{"arm64-v8a", "armeabi-v7a"}
        );

        assertEquals(Arrays.asList(base, baseArm64, feature, featureArm64), selected);
    }

    @Test
    public void keepsUniversalMultiAbiApk() throws IOException {
        File universal = createFakeApk(
                "com.example.app.apk",
                "AndroidManifest.xml",
                "lib/arm64-v8a/libfoo.so",
                "lib/armeabi-v7a/libfoo.so"
        );
        File lang = createFakeApk("config.en.apk", "AndroidManifest.xml");

        List<File> selected = ApkInstaller.selectApksForAbis(
                new File[]{universal, lang},
                new String[]{"arm64-v8a"}
        );

        assertEquals(Arrays.asList(universal, lang), selected);
    }

    @Test
    public void fallsBackToFilenameWhenNoLibEntriesExist() throws IOException {
        File base = createFakeApk("com.x86.app.apk", "AndroidManifest.xml");
        File x8664 = createFakeApk("split_config.x86_64.apk", "AndroidManifest.xml");
        File arm64 = createFakeApk("split_config.arm64_v8a.apk", "AndroidManifest.xml");

        List<File> selected = ApkInstaller.selectApksForAbis(
                new File[]{base, x8664, arm64},
                new String[]{"x86_64", "x86"}
        );

        assertEquals(Arrays.asList(base, x8664), selected);
    }

    @Test
    public void returnsAllApksWhenNoAbiSplitsPresent() throws IOException {
        File base = createFakeApk("com.example.app.apk", "AndroidManifest.xml");
        File lang = createFakeApk("config.vi.apk", "AndroidManifest.xml");

        List<File> selected = ApkInstaller.selectApksForAbis(
                new File[]{base, lang},
                new String[]{"arm64-v8a"}
        );

        assertEquals(Arrays.asList(base, lang), selected);
    }

    @Test
    public void throwsWhenNoCompatibleAbiMatches() throws IOException {
        File base = createFakeApk("com.example.app.apk", "AndroidManifest.xml");
        File arm64 = createFakeApk("config.arm64_v8a.apk", "lib/arm64-v8a/libfoo.so");

        assertThrows(IOException.class, () -> ApkInstaller.selectApksForAbis(
                new File[]{base, arm64},
                new String[]{"x86_64", "x86"}
        ));
    }

    @Test
    public void selectsSingleAbiBaseApkWhenSupported() throws IOException {
        File base = createFakeApk("com.example.app.apk", "AndroidManifest.xml", "lib/armeabi-v7a/libfoo.so");

        List<File> selected = ApkInstaller.selectApksForAbis(
                new File[]{base},
                new String[]{"arm64-v8a", "armeabi-v7a"}
        );

        assertEquals(Collections.singletonList(base), selected);
    }
}
