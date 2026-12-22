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

import android.graphics.Rect;
import android.os.Build;
import android.util.SparseArray;
import android.util.Xml;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.annotation.Nullable;

import org.xmlpull.v1.XmlSerializer;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;

import io.py2nium.server.core.UiAutomatorWrapper;
import io.py2nium.server.model.AndroidElement;
import io.py2nium.server.model.ElementCollection;

public class AxNodeDumpHelper {
    private static final String NAMESPACE = "";
    private static final String ENCODING = "UTF-8";
    private static final char DEFAULT_INVALID_CHAR_REPLACEMENT = '?';
    public static final String MAP_INDEX_STR = "map-index";

    @Nullable
    private final AccessibilityNodeInfo mRoot;
    private final boolean mIsIndexing;
    private final boolean mDumpInvisibleNode;
    private final SparseArray<AndroidElement> mNodeMapping = new SparseArray<>();

    public AxNodeDumpHelper(@Nullable AccessibilityNodeInfo root, boolean isIndexing, boolean dumpInvisibleNode) {
        this.mRoot = root;
        this.mIsIndexing = isIndexing;
        mDumpInvisibleNode = dumpInvisibleNode;
    }

    public OutputStream toStream() {
        return toDirectStream();
    }

    public InputStream toInputStream() {
        return toDirectStream().toInputStream();
    }

    private DirectByteArrayOutputStream toDirectStream() {
        List<AccessibilityNodeInfo> roots = mRoot == null
                ? AxWindowHelper.getWindowRoots()
                : Collections.singletonList(mRoot);

        DirectByteArrayOutputStream buildStream = new DirectByteArrayOutputStream(16384);
        SparseArray<Rect> displayRectCache = new SparseArray<>();
        try {
            XmlSerializer serializer = Xml.newSerializer();
            serializer.setFeature("http://xmlpull.org/v1/doc/features.html#indent-output", true);
            serializer.setOutput(buildStream, ENCODING);

            serializer.startDocument(ENCODING, true);
            serializer.startTag(NAMESPACE, "hierarchy");
            serializer.attribute(NAMESPACE, "rotation", Integer.toString(UiAutomatorWrapper.getUiDevice().getDisplayRotation()));

            mNodeMapping.clear();

            for (int i = 0; i < roots.size(); i++) {
                AccessibilityNodeInfo rootNode = roots.get(i);
                if (rootNode == null) {
                    continue;
                }
                int displayId = AxNodeHelper.getNodeDisplayId(rootNode);
                Rect displayRect;
                if (displayRectCache.indexOfKey(displayId) < 0) {
                    displayRect = AxNodeHelper.getDisplayRect(displayId);
                    displayRectCache.put(displayId, displayRect);
                } else {
                    displayRect = displayRectCache.get(displayId);
                }
                Rect windowBounds = AxNodeHelper.getWindowBounds(rootNode);
                buildChild(serializer, rootNode, i, displayId, displayRect, windowBounds);
            }

            serializer.endTag(NAMESPACE, "hierarchy");
            serializer.endDocument();
        } catch (IOException e) {
            Logger.e(AxNodeDumpHelper.class, "Failed to dump xml to stream", e);
            throw new RuntimeException(e);
        } finally {
            if (!mIsIndexing && mRoot == null) {
                for (int i = 0; i < roots.size(); i++) {
                    AccessibilityNodeInfo rootNode = roots.get(i);
                    if (rootNode != null) {
                        rootNode.recycle();
                    }
                }
            }
        }
        return buildStream;
    }

    public AndroidElement getElement(int key) {
        return mNodeMapping.get(key);
    }

    public void recycleAllExcept(@Nullable ElementCollection keepElements) {
        IdentityHashMap<AccessibilityNodeInfo, Boolean> keepSet = new IdentityHashMap<>();
        if (mRoot != null) {
            keepSet.put(mRoot, Boolean.TRUE);
        }
        if (keepElements != null) {
            for (int i = 0; i < keepElements.size(); i++) {
                AndroidElement element = keepElements.get(i);
                if (element != null && element.getNode() != null) {
                    keepSet.put(element.getNode(), Boolean.TRUE);
                }
            }
        }

        for (int i = 0; i < mNodeMapping.size(); i++) {
            AndroidElement element = mNodeMapping.valueAt(i);
            if (element != null) {
                AccessibilityNodeInfo node = element.getNode();
                if (node != null && !keepSet.containsKey(node)) {
                    node.recycle();
                }
            }
        }
        mNodeMapping.clear();
    }

    private static String stripXmlAttr(@Nullable CharSequence seq) {
        return seq == null ? "" : StringUtils.stripInvalidXMLChars(seq.toString(), DEFAULT_INVALID_CHAR_REPLACEMENT);
    }

    private void buildChild(
            XmlSerializer serializer,
            AccessibilityNodeInfo node,
            int index,
            int displayId,
            @Nullable Rect displayRect,
            @Nullable Rect windowBounds) throws IOException {
        String className = StringUtils.charSequenceToString(node.getClassName());
        serializer.startTag("", className);
        if (mIsIndexing) {
            int ind = mNodeMapping.size();
            serializer.attribute(NAMESPACE, MAP_INDEX_STR, Integer.toString(ind));
            mNodeMapping.append(ind, new AndroidElement(node, index, displayId));
        }

        for (Attribute attr : AndroidElement.EXPOSED_ATTRIBUTES) {
            String value;
            switch (attr) {
                case INDEX:
                    value = Integer.toString(index);
                    break;
                case CLASS:
                    value = StringUtils.stripInvalidXMLChars(className, DEFAULT_INVALID_CHAR_REPLACEMENT);
                    break;
                case PACKAGE:
                    value = stripXmlAttr(node.getPackageName());
                    break;
                case RESOURCE_ID:
                    value = StringUtils.stripInvalidXMLChars(node.getViewIdResourceName(), DEFAULT_INVALID_CHAR_REPLACEMENT);
                    break;
                case CONTENT_DESC:
                    value = stripXmlAttr(node.getContentDescription());
                    break;
                case TEXT:
                    value = stripXmlAttr(node.getText());
                    break;
                case HINT:
                    value = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ? stripXmlAttr(node.getHintText()) : "";
                    break;
                case PASSWORD:
                    value = Boolean.toString(node.isPassword());
                    break;
                case CHECKABLE:
                    value = Boolean.toString(node.isCheckable());
                    break;
                case CLICKABLE:
                    value = Boolean.toString(node.isClickable());
                    break;
                case LONG_CLICKABLE:
                    value = Boolean.toString(node.isLongClickable());
                    break;
                case ENABLED:
                    value = Boolean.toString(node.isEnabled());
                    break;
                case CHECKED:
                    value = Boolean.toString(node.isChecked());
                    break;
                case DISPLAYED:
                    value = Boolean.toString(node.isVisibleToUser());
                    break;
                case FOCUSABLE:
                    value = Boolean.toString(node.isFocusable());
                    break;
                case FOCUSED:
                    value = Boolean.toString(node.isFocused());
                    break;
                case SCROLLABLE:
                    value = Boolean.toString(node.isScrollable());
                    break;
                case SELECTED:
                    value = Boolean.toString(node.isSelected());
                    break;
                case BOUNDS:
                    value = AxNodeHelper.getBounds(node, displayRect, windowBounds).toShortString();
                    break;
                default:
                    value = "";
                    break;
            }
            serializer.attribute(NAMESPACE, attr.toString(), value);
        }

        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) {
                continue;
            }
            if (child.isVisibleToUser() || mDumpInvisibleNode) {
                try {
                    buildChild(serializer, child, i, displayId, displayRect, windowBounds);
                } finally {
                    if (!mIsIndexing) {
                        child.recycle();
                    }
                }
            } else {
                child.recycle();
            }
        }
        serializer.endTag("", className);
    }

    public String toXMLStr() {
        try (DirectByteArrayOutputStream buildStream = toDirectStream()) {
            return buildStream.toString(ENCODING);
        } catch (IOException e) {
            Logger.e(AxNodeDumpHelper.class, "Failed to convert stream to string", e);
            throw new RuntimeException(e);
        }
    }

    private static final class DirectByteArrayOutputStream extends ByteArrayOutputStream {
        DirectByteArrayOutputStream(int size) {
            super(size);
        }

        InputStream toInputStream() {
            return new ByteArrayInputStream(buf, 0, count);
        }
    }
}
