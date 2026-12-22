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

import android.graphics.Point;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

import io.py2nium.server.utils.Logger;
import io.py2nium.server.utils.ReflectionUtils;

public class PointerGesture {
    private static final Class<?> WRAPPED_CLASS = ReflectionUtils.getClass("androidx.test.uiautomator.PointerGesture");
    private static final Constructor<?> CONSTRUCTOR;
    private static final Method PAUSE_METHOD;
    private static final Method MOVE_METHOD;

    static {
        Constructor<?> ctor = null;
        try {
            ctor = WRAPPED_CLASS.getConstructor(Point.class, long.class, int.class);
            ctor.setAccessible(true);
        } catch (Exception e) {
            Logger.e(PointerGesture.class, "Cannot retrieve native PointerGesture constructor.", e);
        }
        CONSTRUCTOR = ctor;
        PAUSE_METHOD = ReflectionUtils.getMethod(WRAPPED_CLASS, "pause", long.class);
        MOVE_METHOD = ReflectionUtils.getMethod(WRAPPED_CLASS, "move", Point.class, int.class);
    }

    private Object wrappedInstance;

    public PointerGesture(Point startPoint, int displayId) {
        this(startPoint, 0, displayId);
    }

    public PointerGesture(Point startPoint, long initialDelay, int displayId) {
        try {
            if (CONSTRUCTOR != null) {
                wrappedInstance = CONSTRUCTOR.newInstance(startPoint, initialDelay, displayId);
            }
        } catch (Exception e) {
            Logger.e(PointerGesture.class, "Cannot create native PointerGesture instance.", e);
        }
    }

    public PointerGesture(Object wrappedInstance) {
        this.wrappedInstance = wrappedInstance;
    }

    public PointerGesture pause(long time) {
        if (wrappedInstance != null && PAUSE_METHOD != null) {
            try {
                ReflectionUtils.invokeMethod(PAUSE_METHOD, wrappedInstance, time);
            } catch (Exception e) {
                /* ignored */
            }
        }
        return this;
    }

    public PointerGesture move(Point dest, int speed) {
        if (wrappedInstance != null && MOVE_METHOD != null) {
            try {
                ReflectionUtils.invokeMethod(MOVE_METHOD, wrappedInstance, dest, speed);
            } catch (Exception e) {
                /* ignored */
            }
        }
        return this;
    }

    public Object getWrappedInstance() {
        return wrappedInstance;
    }

    public static Class<?> getWrappedClass() {
        return WRAPPED_CLASS;
    }
}
