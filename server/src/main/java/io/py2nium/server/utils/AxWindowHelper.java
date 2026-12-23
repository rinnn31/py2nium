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
import android.os.SystemClock;
import android.util.SparseArray;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import androidx.test.uiautomator.UiDevice;

import java.util.ArrayList;
import java.util.List;

import io.py2nium.server.core.UiAutomatorWrapper;

public class AxWindowHelper {
    private static final long AX_ROOT_RETRIEVAL_TIMEOUT_MS = 10000;
    private static final long AX_ROOT_RETRIEVAL_INTERVAL_MS = 250;

    public static List<AccessibilityWindowInfo> getWindows() {
        if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            final List<AccessibilityWindowInfo> windowList = new ArrayList<>();
            final SparseArray<List<AccessibilityWindowInfo>> allWindows = UiAutomatorWrapper.getUiAutomation().getWindowsOnAllDisplays();
            for (int index = 0; index < allWindows.size(); index++) {
                windowList.addAll(allWindows.valueAt(index));
            }
            return windowList;
        }
        return UiAutomatorWrapper.getUiAutomation().getWindows();
    }

    public static List<AccessibilityNodeInfo> getWindowRoots() {
        List<AccessibilityNodeInfo> roots = new ArrayList<>();

        AccessibilityNodeInfo root = UiAutomatorWrapper.getUiAutomation().getRootInActiveWindow();
        if (root != null) {
            roots.add(root);
        }

        List<AccessibilityWindowInfo> windows = getWindows();
        try {
            for (int i = 0; i < windows.size(); i++) {
                AccessibilityWindowInfo window = windows.get(i);
                if (window == null) {
                    continue;
                }
                AccessibilityNodeInfo windowRoot = window.getRoot();
                if (windowRoot != null) {
                    if (windowRoot.equals(root)) {
                        windowRoot.recycle();
                    } else {
                        roots.add(windowRoot);
                    }
                }
            }
        } finally {
            for (int i = 0; i < windows.size(); i++) {
                AccessibilityWindowInfo window = windows.get(i);
                if (window != null) {
                    window.recycle();
                }
            }
        }

        return roots;
    }

    public static AccessibilityNodeInfo getActiveWindowRoot() {
        long startTime = System.currentTimeMillis();
        AccessibilityNodeInfo root = null;
        while (System.currentTimeMillis() - startTime < AX_ROOT_RETRIEVAL_TIMEOUT_MS) {
            root = UiAutomatorWrapper.getUiAutomation().getRootInActiveWindow();
            if (root != null) {
                break;
            }

            SystemClock.sleep(AX_ROOT_RETRIEVAL_INTERVAL_MS);
        }
        return root;
    }
}
