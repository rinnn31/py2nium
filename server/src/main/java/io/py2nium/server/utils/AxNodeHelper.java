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

import android.annotation.SuppressLint;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Build;
import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import androidx.annotation.Nullable;

import io.py2nium.server.model.AndroidDevice;

public class AxNodeHelper {
    public static @Nullable Rect getDisplayRect(int displayId) {
        final boolean isDisplayAccessible = AndroidDevice.getInstance().getDisplayById(displayId) != null;
        if (!isDisplayAccessible) {
            return null;
        }
        Point displaySize = DeviceUtils.getDisplaySize(displayId);
        return new Rect(0, 0, displaySize.x, displaySize.y);
    }

    public static @Nullable Rect getWindowBounds(@Nullable AccessibilityNodeInfo node) {
        if (node == null) {
            return null;
        }
        AccessibilityWindowInfo window = node.getWindow();
        if (window == null) {
            return null;
        }
        try {
            Rect bounds = new Rect();
            window.getBoundsInScreen(bounds);
            return bounds;
        } finally {
            window.recycle();
        }
    }

    public static Rect getBounds(@Nullable AccessibilityNodeInfo node) {
        int displayId = getNodeDisplayId(node);
        Rect screen = getDisplayRect(displayId);
        if (node == null) {
            return screen == null ? new Rect() : screen;
        }
        return getVisibleBoundsInScreen(node, screen, false);
    }

    public static Rect getBounds(@Nullable AccessibilityNodeInfo node, @Nullable Rect displayRect, @Nullable Rect windowBounds) {
        if (node == null) {
            return displayRect == null ? new Rect() : new Rect(displayRect);
        }
        Rect nodeRect = new Rect();
        node.getBoundsInScreen(nodeRect);

        nodeRect.intersect(displayRect == null ? new Rect() : displayRect);

        if (windowBounds != null) {
            nodeRect.intersect(windowBounds);
        }
        return nodeRect;
    }

    @SuppressLint("CheckResult")
    private static Rect getVisibleBoundsInScreen(AccessibilityNodeInfo node, Rect displayRect, boolean trimScrollableParent) {
        Rect nodeRect = new Rect();
        node.getBoundsInScreen(nodeRect);

        if (displayRect == null) {
            displayRect = new Rect();
        }
        nodeRect.intersect(displayRect);

        Rect bounds = new Rect();
        AccessibilityWindowInfo window = node.getWindow();
        if (window != null) {
            try {
                window.getBoundsInScreen(bounds);
            } finally {
                window.recycle();
            }
            nodeRect.intersect(bounds);
        }

        if (trimScrollableParent) {
            AccessibilityNodeInfo ancestor = node.getParent();
            while (ancestor != null) {
                AccessibilityNodeInfo next = null;
                try {
                    if (ancestor.isScrollable()) {
                        Rect ancestorRect = getVisibleBoundsInScreen(
                                ancestor, displayRect, true
                        );
                        nodeRect.intersect(ancestorRect);
                        break;
                    }
                    next = ancestor.getParent();
                } finally {
                    ancestor.recycle();
                }
                ancestor = next;
            }
        }

        return nodeRect;
    }

    public static int getNodeDisplayId(AccessibilityNodeInfo node) {
        if (node != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            AccessibilityWindowInfo window = node.getWindow();
            if (window != null) {
                try {
                    return window.getDisplayId();
                } finally {
                    window.recycle();
                }
            }
        }
        return Display.DEFAULT_DISPLAY;
    }


}
