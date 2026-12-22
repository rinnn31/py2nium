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

import java.util.List;

import io.netty.buffer.ByteBufUtil;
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

public class HttpHandlerImpl extends SimpleChannelInboundHandler<FullHttpRequest> {
    private static final String API_PREFIX = "/py2nium/";

    private final List<CommandHandler> mHandlersList;
    public HttpHandlerImpl(List<CommandHandler> handlersList) {
        this.mHandlersList = handlersList;
    }

    public CommandHandler getHandler(String path, HttpMethod method) {
        for (CommandHandler handler : mHandlersList) {
            if (handler.isMethodSupported(method) && isPathMatch(path, handler.getMappedPath())) {
                return handler;
            }
        }
        return null;
    }

    private void extractUrlParams(String actualPath, String mappedPath, HttpReq req) {
        actualPath = StringUtils.trim(actualPath, '/');
        mappedPath = StringUtils.trim(mappedPath, '/');
        String[] actualUriParts = actualPath.split("/");
        String[] mappedUriParts = mappedPath.split("/" );

        if(actualUriParts.length != mappedUriParts.length) {
            return;
        }
        for(int i = 0; i<actualUriParts.length; i++) {
            if(mappedUriParts[i].startsWith(":")) {
                req.putExtraData(mappedUriParts[i], actualUriParts[i]);
            }
        }
    }

    public boolean isPathMatch(String actualPath, String mappedUri) {
        actualPath = StringUtils.trim(actualPath, '/');
        mappedUri = StringUtils.trim(mappedUri, '/');
        String[] actualPathParts = actualPath.split("/");
        String[] mappedPathParts = mappedUri.split("/");

        if(actualPathParts.length != mappedPathParts.length) {
            return false;
        }
        for(int i = 0; i<mappedPathParts.length; i++) {
            if(mappedPathParts[i].startsWith(":")) {
                continue;
            }
            if(!mappedPathParts[i].equals(actualPathParts[i])) {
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

            if(StringUtils.isNullOrEmpty(path) || !path.startsWith(API_PREFIX)) {
                Py2niumResponse.error(new UnknowPathException("Path must be started with " + API_PREFIX)).writeTo(response);
            } else {
                path = path.substring(API_PREFIX.length());

                // Check ping pong request
                if ("ping".equals(path)) {
                    ByteBufUtil.writeAscii(response.content(), "pong");
                    response.headers().set("Content-Length", response.content().readableBytes());
                    response.headers().set("Content-Type", "text/plain");
                } else {

                    CommandHandler handler = getHandler(path, request.method());

                    if (handler != null) {
                        HttpReq req = new HttpReq(request);
                        extractUrlParams(path, handler.getMappedPath(), req);
                        handler.safeHandle(req).writeTo(response);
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
