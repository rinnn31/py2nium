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


package io.py2nium.server.model.api;

import com.google.gson.annotations.SerializedName;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import io.py2nium.server.common.annotation.RequiredField;
import io.py2nium.server.common.exceptions.InvalidInputException;

public abstract class InputModel {
    private static final ConcurrentHashMap<Class<?>, FieldMeta[]> FIELD_META_CACHE = new ConcurrentHashMap<>();

    private static FieldMeta[] getFieldMetas(Class<?> clazz) {
        FieldMeta[] cached = FIELD_META_CACHE.get(clazz);
        if (cached != null) {
            return cached;
        }

        List<FieldMeta> metas = new ArrayList<>();
        Class<?> current = clazz;
        while (current != null && current != InputModel.class) {
            for (Field field : current.getDeclaredFields()) {
                field.setAccessible(true);
                String fieldName = field.getName();
                SerializedName serializedName = field.getAnnotation(SerializedName.class);
                if (serializedName != null && !serializedName.value().trim().isEmpty()) {
                    fieldName = serializedName.value();
                }
                boolean required = field.isAnnotationPresent(RequiredField.class);
                metas.add(new FieldMeta(field, fieldName, required));
            }
            current = current.getSuperclass();
        }

        FieldMeta[] result = metas.toArray(new FieldMeta[0]);
        FieldMeta[] existing = FIELD_META_CACHE.putIfAbsent(clazz, result);
        return existing != null ? existing : result;
    }

    public void validate() {
        Class<?> clazz = this.getClass();
        for (FieldMeta meta : getFieldMetas(clazz)) {
            try {
                Object fieldValue = meta.field.get(this);
                if (fieldValue == null && meta.required) {
                    throw new InvalidInputException(String.format("%s: Field '%s' is required", clazz.getSimpleName(), meta.fieldName));
                }
                if (fieldValue instanceof InputModel) {
                    ((InputModel) fieldValue).validate();
                }
                if (fieldValue instanceof InputModel[]) {
                    for (InputModel model : (InputModel[]) fieldValue) {
                        model.validate();
                    }
                }
            } catch (IllegalAccessException ignored) {
                continue;
            }
        }
    }

    private static final class FieldMeta {
        final Field field;
        final String fieldName;
        final boolean required;

        FieldMeta(Field field, String fieldName, boolean required) {
            this.field = field;
            this.fieldName = fieldName;
            this.required = required;
        }
    }
}
