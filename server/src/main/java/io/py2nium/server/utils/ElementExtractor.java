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

import android.os.SystemClock;
import android.util.LruCache;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.annotation.Nullable;

import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.s9api.XPathExecutable;
import net.sf.saxon.s9api.XPathSelector;
import net.sf.saxon.s9api.XdmItem;
import net.sf.saxon.s9api.XdmNode;
import net.sf.saxon.s9api.XdmNodeKind;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import javax.xml.transform.stream.StreamSource;

import io.py2nium.server.model.AndroidElement;
import io.py2nium.server.model.ElementCollection;
import io.py2nium.server.model.ElementMatcher;
import io.py2nium.server.model.api.ByModel;

public class ElementExtractor {

    static final long FIND_ELEMENT_DELAY_TIME = 200;
    private static final Processor SAXON_PROCESSOR = new Processor(false);
    private static final LruCache<String, XPathExecutable> XPATH_CACHE = new LruCache<>(64);

    private static XPathExecutable getCompiledXPath(String expression) throws SaxonApiException {
        XPathExecutable cached = XPATH_CACHE.get(expression);
        if (cached != null) {
            return cached;
        }
        XPathExecutable compiled = SAXON_PROCESSOR.newXPathCompiler().compile(expression);
        XPATH_CACHE.put(expression, compiled);
        return compiled;
    }

    public static ElementCollection findElementsByXpath(@Nullable AndroidElement element, String expression, boolean singleMode, boolean findInvisibleElement) {
        AxNodeDumpHelper dumper = new AxNodeDumpHelper(element == null ? null : element.getNode(), true, findInvisibleElement);
        ElementCollection matchedElements = new ElementCollection();
        try {
            XdmNode doc;
            try (InputStream xmlStream = dumper.toInputStream()) {
                doc = SAXON_PROCESSOR.newDocumentBuilder().build(new StreamSource(xmlStream));
            }

            XPathSelector selector = getCompiledXPath(expression).load();
            selector.setContextItem(doc);

            for (XdmItem item : selector.evaluate()) {
                if (!(item instanceof XdmNode)) continue;
                XdmNode node = (XdmNode) item;
                if (node.getNodeKind() != XdmNodeKind.ELEMENT || node.attribute(AxNodeDumpHelper.MAP_INDEX_STR) == null) continue;

                AndroidElement curElement = dumper.getElement(Integer.parseInt(node.attribute(AxNodeDumpHelper.MAP_INDEX_STR)));
                if (!findInvisibleElement && curElement.getAttributeValue(Attribute.DISPLAYED).equals(false)) {
                    continue;
                }

                matchedElements.add(curElement);
                if (singleMode && matchedElements.size() == 1) break;
            }
        } catch (SaxonApiException | IOException e) {
            throw new RuntimeException(e);
        } finally {
            dumper.recycleAllExcept(matchedElements);
        }
        return matchedElements;
    }

    public static ElementCollection findElementsByMatcher(
            @Nullable AndroidElement element, ElementMatcher matcher, boolean singleMode, boolean findInvisibleElement) {

        ElementCollection matchedElements = new ElementCollection();
        if (element == null) {
            List<AccessibilityNodeInfo> roots = AxWindowHelper.getWindowRoots();
            for (int i = 0; i < roots.size(); i++) {
                AccessibilityNodeInfo root = roots.get(i);
                if (root == null) {
                    continue;
                }
                if (singleMode && matchedElements.size() >= 1) {
                    root.recycle();
                    continue;
                }
                int displayId = AxNodeHelper.getNodeDisplayId(root);
                matchNodeRecursive(root, i, displayId, matcher, singleMode, findInvisibleElement, matchedElements, false);
            }
        } else {
            matchNodeRecursive(element.getNode(), 0, element.getDisplayId(), matcher, singleMode, findInvisibleElement, matchedElements, true);
        }

        return matchedElements;
    }

    private static void matchNodeRecursive(
            AccessibilityNodeInfo node,
            int index,
            int displayId,
            ElementMatcher matcher,
            boolean singleMode,
            boolean findInvisibleElement,
            ElementCollection matchedElements,
            boolean callerOwnsNode) {
        if (!findInvisibleElement && !node.isVisibleToUser()) {
            if (!callerOwnsNode) {
                node.recycle();
            }
            return;
        }

        AndroidElement candidate = new AndroidElement(node, index, displayId);
        boolean keepNode = false;
        if (matcher.isMatched(candidate)) {
            matchedElements.add(candidate);
            keepNode = true;
        }

        if (!(singleMode && matchedElements.size() >= 1)) {
            int childCount = node.getChildCount();
            for (int i = 0; i < childCount; i++) {
                if (singleMode && matchedElements.size() >= 1) {
                    break;
                }
                AccessibilityNodeInfo child = node.getChild(i);
                if (child == null) {
                    continue;
                }
                matchNodeRecursive(child, i, displayId, matcher, singleMode, findInvisibleElement, matchedElements, false);
            }
        }

        if (!keepNode && !callerOwnsNode) {
            node.recycle();
        }
    }

    public static ElementCollection find(@Nullable AndroidElement rootElement, ByModel by, boolean singleMode, long timeout) {
        ElementCollection collection = new ElementCollection();
        ElementMatcher matcher = "selector".equals(by.locator) ? by.getMatcher() : null;
        long deadline = SystemClock.uptimeMillis() + timeout;
        do {
            switch (by.locator) {
                case "xpath":
                    collection.addAll(findElementsByXpath(rootElement, (String) by.value, singleMode, by.findInvisibleElement));
                    break;
                case "selector":
                    collection.addAll(findElementsByMatcher(rootElement, matcher, singleMode, by.findInvisibleElement));
                    break;
                default:
                    throw new IllegalArgumentException("Invalid locator.");
            }

            if (collection.size() != 0) {
                break;
            }
            long remaining = deadline - SystemClock.uptimeMillis();
            if (remaining <= 0) {
                break;
            }
            SystemClock.sleep(Math.min(FIND_ELEMENT_DELAY_TIME, remaining));
        } while (true);

        return collection;
    }
}
