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


import android.net.Uri;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.netty.buffer.ByteBufUtil;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.util.ReferenceCountUtil;
import io.py2nium.server.BuildConfig;
import io.py2nium.server.common.exceptions.UnknowPathException;
import io.py2nium.server.handler.CommandHandler;
import io.py2nium.server.utils.Logger;
import io.py2nium.server.utils.StringUtils;

@ChannelHandler.Sharable
public class HttpHandlerImpl extends SimpleChannelInboundHandler<FullHttpRequest> {
    private static final String API_PREFIX = "/py2nium/";

    private final Map<String, List<CommandHandler>> mStaticRoutes = new HashMap<>();
    private final Map<Integer, List<DynamicRoute>> mDynamicRoutesByCount = new HashMap<>();

    public HttpHandlerImpl(List<CommandHandler> handlersList) {
        for (CommandHandler handler : handlersList) {
            String trimmedMapped = StringUtils.trim(handler.getMappedPath(), '/');
            String[] segments = splitBySlash(trimmedMapped);
            boolean hasParam = false;
            boolean[] isParam = new boolean[segments.length];
            for (int i = 0; i < segments.length; i++) {
                if (segments[i].startsWith(":")) {
                    isParam[i] = true;
                    hasParam = true;
                }
            }

            if (hasParam) {
                List<DynamicRoute> routes = mDynamicRoutesByCount.get(segments.length);
                if (routes == null) {
                    routes = new ArrayList<>();
                    mDynamicRoutesByCount.put(segments.length, routes);
                }
                routes.add(new DynamicRoute(handler, segments, isParam));
            } else {
                List<CommandHandler> routes = mStaticRoutes.get(trimmedMapped);
                if (routes == null) {
                    routes = new ArrayList<>();
                    mStaticRoutes.put(trimmedMapped, routes);
                }
                routes.add(handler);
            }
        }
    }

    private static String[] splitBySlash(String trimmedPath) {
        if (trimmedPath == null || trimmedPath.isEmpty()) {
            return new String[]{""};
        }
        int len = trimmedPath.length();
        int count = 1;
        for (int i = 0; i < len; i++) {
            if (trimmedPath.charAt(i) == '/') {
                count++;
            }
        }
        String[] parts = new String[count];
        int partIndex = 0;
        int start = 0;
        for (int i = 0; i < len; i++) {
            if (trimmedPath.charAt(i) == '/') {
                parts[partIndex++] = trimmedPath.substring(start, i);
                start = i + 1;
            }
        }
        parts[partIndex] = trimmedPath.substring(start);
        return parts;
    }

    public CommandHandler getHandler(String path, HttpMethod method) {
        String trimmedPath = StringUtils.trim(path, '/');
        List<CommandHandler> staticCandidates = mStaticRoutes.get(trimmedPath);
        if (staticCandidates != null) {
            for (CommandHandler handler : staticCandidates) {
                if (handler.isMethodSupported(method)) {
                    return handler;
                }
            }
        }

        String[] actualParts = splitBySlash(trimmedPath);
        List<DynamicRoute> dynamicCandidates = mDynamicRoutesByCount.get(actualParts.length);
        if (dynamicCandidates != null) {
            for (DynamicRoute route : dynamicCandidates) {
                if (route.handler.isMethodSupported(method) && route.matches(actualParts)) {
                    return route.handler;
                }
            }
        }
        return null;
    }

    public boolean isPathMatch(String actualPath, String mappedUri) {
        String[] actualPathParts = splitBySlash(StringUtils.trim(actualPath, '/'));
        String[] mappedPathParts = splitBySlash(StringUtils.trim(mappedUri, '/'));

        if (actualPathParts.length != mappedPathParts.length) {
            return false;
        }
        for (int i = 0; i < mappedPathParts.length; i++) {
            if (mappedPathParts[i].startsWith(":")) {
                continue;
            }
            if (!mappedPathParts[i].equals(actualPathParts[i])) {
                return false;
            }
        }
        return true;
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest request) {
        FullHttpResponse response = new DefaultFullHttpResponse(request.protocolVersion(), HttpResponseStatus.OK);
        boolean responseWritten = false;
        try {
            String uri = request.uri();
            String path = Uri.parse(uri).getPath();
            Logger.i(this.getClass(), String.format("Handling request: %s -> %s", request.method().name(), uri));

            if (StringUtils.isNullOrEmpty(path) || !path.startsWith(API_PREFIX)) {
                Py2niumResponse.error(new UnknowPathException("Path must be started with " + API_PREFIX)).writeTo(response);
            } else {
                path = path.substring(API_PREFIX.length());

                // Check ping pong request
                if ("ping".equals(path)) {
                    ByteBufUtil.writeAscii(response.content(), "pong");
                    response.headers().set("Content-Length", response.content().readableBytes());
                    response.headers().set("Content-Type", "text/plain");
                } else {
                    String trimmedPath = StringUtils.trim(path, '/');
                    CommandHandler matchedHandler = null;
                    DynamicRoute matchedDynamicRoute = null;
                    String[] actualParts = null;

                    List<CommandHandler> staticCandidates = mStaticRoutes.get(trimmedPath);
                    if (staticCandidates != null) {
                        for (CommandHandler candidate : staticCandidates) {
                            if (candidate.isMethodSupported(request.method())) {
                                matchedHandler = candidate;
                                break;
                            }
                        }
                    }

                    if (matchedHandler == null) {
                        actualParts = splitBySlash(trimmedPath);
                        List<DynamicRoute> dynamicCandidates = mDynamicRoutesByCount.get(actualParts.length);
                        if (dynamicCandidates != null) {
                            for (DynamicRoute route : dynamicCandidates) {
                                if (route.handler.isMethodSupported(request.method()) && route.matches(actualParts)) {
                                    matchedHandler = route.handler;
                                    matchedDynamicRoute = route;
                                    break;
                                }
                            }
                        }
                    }

                    if (matchedHandler != null) {
                        HttpReq req = new HttpReq(request);
                        if (matchedDynamicRoute != null) {
                            matchedDynamicRoute.extractParams(actualParts, req);
                        }
                        matchedHandler.safeHandle(req).writeTo(response);
                    } else {
                        Logger.i(this.getClass(), String.format("Cannot find handler for query: %s -> %s", request.method().name(), uri));
                        Py2niumResponse.error(new UnknowPathException("Cannot find handler for path:" + uri)).writeTo(response);
                    }
                }
            }

            // Include server api version to response header
            response.headers().add("X-Api-Version", BuildConfig.VERSION_NAME);

            ctx.writeAndFlush(response);
            responseWritten = true;
        } finally {
            if (!responseWritten) {
                ReferenceCountUtil.safeRelease(response);
            }
        }
    }

    private static final class DynamicRoute {
        final CommandHandler handler;
        final String[] segments;
        final boolean[] isParam;

        DynamicRoute(CommandHandler handler, String[] segments, boolean[] isParam) {
            this.handler = handler;
            this.segments = segments;
            this.isParam = isParam;
        }

        boolean matches(String[] actualParts) {
            for (int i = 0; i < segments.length; i++) {
                if (!isParam[i] && !segments[i].equals(actualParts[i])) {
                    return false;
                }
            }
            return true;
        }

        void extractParams(String[] actualParts, HttpReq req) {
            for (int i = 0; i < segments.length; i++) {
                if (isParam[i]) {
                    req.putExtraData(segments[i], actualParts[i]);
                }
            }
        }
    }

    @Override
    public void channelReadComplete(ChannelHandlerContext ctx) {
        ctx.flush();
        ctx.fireChannelReadComplete();
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) throws Exception {
        ctx.close();
        super.exceptionCaught(ctx, cause);
    }
}
