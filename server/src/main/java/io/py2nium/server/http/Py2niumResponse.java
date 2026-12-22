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


package io.py2nium.server.http;

import com.google.gson.annotations.SerializedName;

import java.util.HashMap;
import java.util.Map;

import io.netty.buffer.ByteBufUtil;
import io.netty.handler.codec.http.FullHttpResponse;
import io.py2nium.server.common.exceptions.Py2niumException;
import io.py2nium.server.utils.ModelConverter;

public class Py2niumResponse {
    private final boolean success;
    private final Object data;
    private final Throwable throwable;

    public Py2niumResponse(boolean success, Object data, Throwable throwable) {
        this.success = success;
        this.data = data;
        this.throwable = throwable;
    }

    public static Py2niumResponse success(Object data) {
        return new Py2niumResponse(true, data, null);
    }

    public static Py2niumResponse error(Throwable throwable) {
        return new Py2niumResponse(false, null, throwable);
    }

    public boolean isSuccess() {
        return success;
    }

    public Object getData() {
        return data;
    }

    public Throwable getThrowable() {
        return throwable;
    }

    public void writeTo(FullHttpResponse response) {
        response.headers().set("Content-Type", "application/json");

        Map<String, Object> body = new HashMap<>();
        body.put("success", success);
        body.put("data", data);
        if (throwable != null) {
            Error error = new Error();
            error.errorMessage = throwable.getMessage();
            error.errorType = throwable.getClass().getName();

            if (throwable instanceof Py2niumException) {
                Py2niumException py2niumException = (Py2niumException) throwable;
                error.metadata = py2niumException.getMetadata();

                response.setStatus(py2niumException.getHttpStatus());
            } else {
                response.setStatus(io.netty.handler.codec.http.HttpResponseStatus.INTERNAL_SERVER_ERROR);
            }

            body.put("error", error);
        }

        String json = ModelConverter.toJson(body);
        ByteBufUtil.writeUtf8(response.content(), json);
        response.headers().set("Content-Length", response.content().readableBytes());
    }

    public static class Error {
        @SerializedName("error_message")
        public String errorMessage;

        @SerializedName("error_type")
        public String errorType;

        @SerializedName("metadata")
        public Map<String, Object> metadata;
    }
}
