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

import android.app.UiAutomation;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.TimeoutException;

import io.py2nium.server.core.UiAutomatorWrapper;

public class AxEventHelper {
    private static AxEventHelper INSTANCE;
    private static final int MAX_DELTA_TIME = 5 * 60 * 1000;
    private static final int MAX_EVENTS = 1000;
    private final UiAutomation mUiAutomation;
    private final Deque<AccessibilityEvent> mEvents;

    public static synchronized AxEventHelper getInstance() {
        if (INSTANCE == null) {
            INSTANCE = new AxEventHelper();
        }
        return INSTANCE;
    }

    public static synchronized void shutdownIfInitialized() {
        if (INSTANCE != null) {
            INSTANCE.mUiAutomation.setOnAccessibilityEventListener(null);
            synchronized (INSTANCE.mEvents) {
                AccessibilityEvent event;
                while ((event = INSTANCE.mEvents.pollFirst()) != null) {
                    event.recycle();
                }
            }
            INSTANCE = null;
        }
    }

    private AxEventHelper() {
        mEvents = new ArrayDeque<>();
        // UiDevice installs its query listener on construction. Initialize it first so
        // its first use cannot replace the server's single UiAutomation listener.
        UiAutomatorWrapper.getUiDevice();
        mUiAutomation = UiAutomatorWrapper.getUiAutomation();

        mUiAutomation.setOnAccessibilityEventListener((event) -> {
            synchronized (mEvents) {
                long currentUptime = SystemClock.uptimeMillis();
                clearOldEvents(currentUptime);

                AccessibilityEvent newEvent = AccessibilityEvent.obtain(event);
                mEvents.addLast(newEvent);
            }
        });
    }

    private void clearOldEvents(long currentUptime) {
        while (!mEvents.isEmpty()) {
            AccessibilityEvent oldest = mEvents.peekFirst();
            if (oldest == null) {
                break;
            }
            if (currentUptime - oldest.getEventTime() > MAX_DELTA_TIME || mEvents.size() >= MAX_EVENTS) {
                mEvents.pollFirst();
                oldest.recycle();
            } else {
                break;
            }
        }
    }

    public AccessibilityEvent getLatestEvent() {
        synchronized (mEvents) {
            AccessibilityEvent latest = mEvents.peekLast();
            return latest == null ? null : AccessibilityEvent.obtain(latest);
        }
    }

    public AccessibilityEvent getEvent(int eventId, long maxDeltaTime) {
        synchronized (mEvents) {
            if (maxDeltaTime < 0) {
                return null;
            }
            long currentUptime = SystemClock.uptimeMillis();
            Iterator<AccessibilityEvent> it = mEvents.descendingIterator();
            while (it.hasNext()) {
                AccessibilityEvent event = it.next();
                if (currentUptime - event.getEventTime() > maxDeltaTime) {
                    break;
                }
                if (event.getEventType() == eventId) {
                    return AccessibilityEvent.obtain(event);
                }
            }
            return null;
        }
    }

    public List<AccessibilityEvent> getEventsByTime(int deltaTime) {
        synchronized (mEvents) {
            if (deltaTime < 0) {
                return Collections.emptyList();
            }
            if (deltaTime > MAX_DELTA_TIME) {
                Logger.w(AxEventHelper.class, "Requested delta time is too large, setting to max value");
                deltaTime = MAX_DELTA_TIME;
            }

            long currentUptime = SystemClock.uptimeMillis();
            List<AccessibilityEvent> events = new ArrayList<>();
            Iterator<AccessibilityEvent> it = mEvents.descendingIterator();
            while (it.hasNext()) {
                AccessibilityEvent event = it.next();
                if (currentUptime - event.getEventTime() > deltaTime) {
                    break;
                }
                events.add(AccessibilityEvent.obtain(event));
            }
            return events;
        }
    }

    public List<AccessibilityEvent> getEventsByCount(int count) {
        synchronized (mEvents) {
            if (count <= 0) {
                return Collections.emptyList();
            }
            if (count > mEvents.size()) {
                Logger.w(AxEventHelper.class, "Requested count is too large, setting to current available event count");
                count = mEvents.size();
            }

            List<AccessibilityEvent> events = new ArrayList<>(count);
            Iterator<AccessibilityEvent> it = mEvents.descendingIterator();
            while (it.hasNext() && events.size() < count) {
                events.add(AccessibilityEvent.obtain(it.next()));
            }
            return events;
        }
    }
    public boolean waitForEvent(int eventId, long timeout) {
        Runnable emptyRunnable = () -> {};
        UiAutomation.AccessibilityEventFilter filter = (event) -> {
            return event.getEventType() == eventId;
        };

        try {
            mUiAutomation.executeAndWaitForEvent(emptyRunnable, filter, timeout).recycle();
            return true;
        } catch (TimeoutException e) {
            return false;
        }catch (Exception e) {
            Logger.e(AxEventHelper.class, "Error while waiting for event", e);
            return false;
        }
    }
}
