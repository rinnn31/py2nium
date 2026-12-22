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

import androidx.annotation.NonNull;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

import io.py2nium.server.common.exceptions.Py2niumException;

public class ReflectionUtils {
    private static final Class<?>[] EMPTY_CLASSES = new Class<?>[0];
    private static final ConcurrentHashMap<String, Class<?>> CLASS_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<MethodKey, Method> METHOD_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<FieldKey, Field> FIELD_CACHE = new ConcurrentHashMap<>();

    public static Method getMethod(@NonNull final Class<?> clazz, @NonNull final String methodName, Class<?>... parameterTypes) {
        MethodKey key = new MethodKey(clazz, methodName, parameterTypes);
        Method cached = METHOD_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        try {
            Method method = clazz.getDeclaredMethod(methodName, parameterTypes);
            method.setAccessible(true);
            Method existing = METHOD_CACHE.putIfAbsent(key, method);
            return existing != null ? existing : method;
        } catch (NoSuchMethodException e) {
            String err = String.format("Cannot retrieve %s method from class %s with params %s", methodName, clazz.getSimpleName(), Arrays.toString(parameterTypes));
            Logger.e(ReflectionUtils.class, err, e);
            throw new Py2niumException(err);
        }
    }

    public static Method getMethod(@NonNull final String className, @NonNull final String methodName, final Class<?>... parameterTypes) {
        return getMethod(getClass(className), methodName, parameterTypes);
    }

    public static Object invokeMethod(@NonNull final Method method, final Object object, Object... args) {
        try {
            if (!method.isAccessible()) {
                method.setAccessible(true);
            }
            return method.invoke(object, args);
        } catch (Exception e) {
            String err = String.format("Failed to invoke method %s on object %s with params %s",
                    method.getName(), object, Arrays.toString(args));
            Logger.e(ReflectionUtils.class, err, e);
            throw new Py2niumException(err);
        }
    }

    public static Class<?> getClass(@NonNull final String className) {
        Class<?> cached = CLASS_CACHE.get(className);
        if (cached != null) {
            return cached;
        }
        try {
            Class<?> clazz = Class.forName(className);
            Class<?> existing = CLASS_CACHE.putIfAbsent(className, clazz);
            return existing != null ? existing : clazz;
        } catch (ClassNotFoundException e) {
            String err = String.format("Cannot find Class for name '%s'", className);
            Logger.e(ReflectionUtils.class, err, e);
            throw new Py2niumException(err);
        }
    }

    private static Field resolveField(@NonNull final Class<?> clazz, @NonNull final String fieldName) {
        FieldKey key = new FieldKey(clazz, fieldName);
        Field cached = FIELD_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        try {
            Field field = clazz.getDeclaredField(fieldName);
            field.setAccessible(true);
            Field existing = FIELD_CACHE.putIfAbsent(key, field);
            return existing != null ? existing : field;
        } catch (NoSuchFieldException e) {
            String err = String.format("Cannot find field with name '%s' in class %s", fieldName, clazz.getName());
            Logger.e(ReflectionUtils.class, err, e);
            throw new Py2niumException(err);
        }
    }

    public static Object getField(@NonNull final Object instance, final String fieldName) {
        Class<?> clazz = instance.getClass();
        Field field = resolveField(clazz, fieldName);
        try {
            return field.get(instance);
        } catch (IllegalAccessException e) {
            String err = String.format("Cannot get value of field %s in object %s", fieldName, instance);
            Logger.e(ReflectionUtils.class, err, e);
            throw new Py2niumException(err);
        }
    }

    public static Object getField(@NonNull final Class<?> clazz, final String fieldName) {
        Field field = resolveField(clazz, fieldName);
        try {
            return field.get(null);
        } catch (IllegalAccessException e) {
            String err = String.format("Cannot get value of static field %s in class %s", fieldName, clazz.getName());
            Logger.e(ReflectionUtils.class, err, e);
            throw new Py2niumException(err);
        }
    }

    private static final class MethodKey {
        final Class<?> clazz;
        final String name;
        final Class<?>[] parameterTypes;
        final int hash;

        MethodKey(Class<?> clazz, String name, Class<?>[] parameterTypes) {
            this.clazz = clazz;
            this.name = name;
            this.parameterTypes = parameterTypes == null || parameterTypes.length == 0
                    ? EMPTY_CLASSES
                    : parameterTypes.clone();
            int h = clazz.hashCode();
            h = 31 * h + name.hashCode();
            h = 31 * h + Arrays.hashCode(this.parameterTypes);
            this.hash = h;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof MethodKey)) return false;
            MethodKey that = (MethodKey) o;
            return hash == that.hash
                    && clazz == that.clazz
                    && name.equals(that.name)
                    && Arrays.equals(parameterTypes, that.parameterTypes);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }

    private static final class FieldKey {
        final Class<?> clazz;
        final String name;
        final int hash;

        FieldKey(Class<?> clazz, String name) {
            this.clazz = clazz;
            this.name = name;
            this.hash = 31 * clazz.hashCode() + name.hashCode();
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof FieldKey)) return false;
            FieldKey that = (FieldKey) o;
            return hash == that.hash
                    && clazz == that.clazz
                    && name.equals(that.name);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }
}
