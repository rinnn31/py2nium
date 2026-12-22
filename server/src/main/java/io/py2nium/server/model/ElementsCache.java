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


package io.py2nium.server.model;

import android.util.LruCache;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.annotation.NonNull;

import java.util.IdentityHashMap;

import io.py2nium.server.common.exceptions.ElementNotFoundException;

public class ElementsCache {
    private final Object mLock = new Object();
    private final IdentityHashMap<AccessibilityNodeInfo, Integer> mNodeRefCounts = new IdentityHashMap<>();
    private final LruCache<String, AndroidElement> mCache;

    public ElementsCache(int maxSize) {
        mCache = new LruCache<String, AndroidElement>(maxSize) {
            @Override
            protected void entryRemoved(boolean evicted, String key, AndroidElement oldValue, AndroidElement newValue) {
                if (oldValue != null && oldValue != newValue) {
                    releaseNodeLocked(oldValue.getNode());
                }
            }
        };
    }

    public AndroidElement getElement(String UUID) {
        AndroidElement result;
        synchronized (mLock) {
            result = mCache.get(UUID);
        }
        if (result == null) {
            throw new ElementNotFoundException(UUID);
        }
        return result;
    }

    public String putElement(@NonNull AndroidElement element) {
        String uuid = element.getUUID();
        synchronized (mLock) {
            AndroidElement existing = mCache.get(uuid);
            if (existing != element) {
                retainNodeLocked(element.getNode());
                mCache.put(uuid, element);
            }
        }
        return uuid;
    }

    public void clearCache() {
        synchronized (mLock) {
            mCache.evictAll();
            mNodeRefCounts.clear();
        }
    }

    public void remove(String UUID) {
        AndroidElement removed;
        synchronized (mLock) {
            removed = mCache.remove(UUID);
        }
        if (removed == null) {
            throw new ElementNotFoundException(UUID);
        }
    }

    private void retainNodeLocked(AccessibilityNodeInfo node) {
        if (node == null) {
            return;
        }
        Integer count = mNodeRefCounts.get(node);
        mNodeRefCounts.put(node, count == null ? 1 : count + 1);
    }

    private void releaseNodeLocked(AccessibilityNodeInfo node) {
        if (node == null) {
            return;
        }
        Integer count = mNodeRefCounts.get(node);
        if (count == null) {
            return;
        }
        if (count <= 1) {
            mNodeRefCounts.remove(node);
            try {
                node.recycle();
            } catch (IllegalStateException ignored) {
                // Already recycled
            }
        } else {
            mNodeRefCounts.put(node, count - 1);
        }
    }
}
