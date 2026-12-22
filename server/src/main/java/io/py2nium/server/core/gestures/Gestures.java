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


package io.py2nium.server.core.gestures;

import static io.py2nium.server.utils.ReflectionUtils.getField;
import static io.py2nium.server.utils.ReflectionUtils.getMethod;
import static io.py2nium.server.utils.ReflectionUtils.invokeMethod;

import android.graphics.Point;
import android.graphics.Rect;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.Direction;
import androidx.test.uiautomator.UiObject2;

import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

import io.py2nium.server.utils.ReflectionUtils;

public class Gestures {
    private static final Class<?> WRAPPED_CLASS = ReflectionUtils.getClass("androidx.test.uiautomator.Gestures");
    private static final Method DRAG_METHOD = getMethod(
            WRAPPED_CLASS, "drag",
            Point.class, Point.class, int.class, int.class
    );
    private static final Method SWIPE_METHOD = getMethod(
            WRAPPED_CLASS, "swipe",
            Point.class, Point.class, int.class, int.class
    );
    private static final Method SWIPE_RECT_METHOD = getMethod(
            WRAPPED_CLASS, "swipeRect",
            Rect.class, Direction.class, float.class, int.class, int.class
    );
    private static final Method PINCH_CLOSE_METHOD = getMethod(
            WRAPPED_CLASS, "pinchClose",
            Rect.class, float.class, int.class, int.class
    );
    private static final Method PINCH_OPEN_METHOD = getMethod(
            WRAPPED_CLASS, "pinchOpen",
            Rect.class, float.class, int.class, int.class
    );
    private static final ConcurrentHashMap<String, Integer> BASE_SPEED_CACHE = new ConcurrentHashMap<>();

    private final int displayId;

    Gestures(int displayId) {
        this.displayId = displayId;
    }

    public int getDisplayId() {
        return displayId;
    }

    public PointerGesture drag(Point start, Point end, int speed) {
        return new PointerGesture(invokeMethod(DRAG_METHOD, WRAPPED_CLASS, start, end, speed, displayId));
    }

    public PointerGesture swipe(Point start, Point end, int speed) {
        return new PointerGesture(invokeMethod(SWIPE_METHOD, WRAPPED_CLASS, start, end, speed, displayId));
    }

    public PointerGesture swipe(Rect area, Direction direction, float percent, int speed) {
        return new PointerGesture(invokeMethod(SWIPE_RECT_METHOD, WRAPPED_CLASS, area, direction, percent, speed, displayId));
    }

    public PointerGesture[] pinchClose(Rect area, float percent, int speed) {
        return toGesturesArray(
                invokeMethod(PINCH_CLOSE_METHOD, WRAPPED_CLASS, area, percent, speed, displayId)
        );
    }

    public PointerGesture[] pinchOpen(Rect area, float percent, int speed) {
        return toGesturesArray(
                invokeMethod(PINCH_OPEN_METHOD, WRAPPED_CLASS, area, percent, speed, displayId)
        );
    }

    private PointerGesture[] toGesturesArray(Object result) {
        int length = Array.getLength(result);
        PointerGesture[] array = new PointerGesture[length];
        for (int i = 0; i < length; ++i) {
            array[i] = new PointerGesture(Array.get(result, i));
        }
        return array;
    }

    public static float getDisplayDensity() {
        return InstrumentationRegistry.getInstrumentation()
                .getTargetContext().getResources().getDisplayMetrics().density;
    }

    private static int getSpeedValue(String gestureName) {
        Integer cached = BASE_SPEED_CACHE.get(gestureName);
        if (cached != null) {
            return cached;
        }
        String fieldName = "DEFAULT_" + gestureName.toUpperCase(Locale.ROOT) + "_SPEED";
        int value = (int) getField(UiObject2.class, fieldName);
        Integer existing = BASE_SPEED_CACHE.putIfAbsent(gestureName, value);
        return existing != null ? existing : value;
    }

    public static int getDefaultDragSpeed() {
        return (int) (getSpeedValue("drag") * getDisplayDensity());
    }

    public static int getDefaultSwipeSpeed() {
        return (int) (getSpeedValue("swipe") * getDisplayDensity());
    }

    public static int getDefaultScrollSpeed() {
        return (int) (getSpeedValue("scroll") * getDisplayDensity());
    }

    public static int getDefaultFlingSpeed() {
        return (int) (getSpeedValue("fling") * getDisplayDensity());
    }

    public static int getDefaultPinchSpeed() {
        return (int) (getSpeedValue("pinch") * getDisplayDensity());
    }

    public static long getScrollTimeout() {
        // UiObject2.SCROLL_TIMEOUT
        return 1000L;
    }

    public static long getFlingTimeout() {
        // UiObject2.FLING_TIMEOUT
        return 5000L;
    }
}
