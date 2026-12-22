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

import java.util.ArrayList;
import java.util.List;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.util.concurrent.DefaultEventExecutorGroup;
import io.netty.util.concurrent.EventExecutorGroup;
import io.py2nium.server.handler.CommandHandler;

public class HttpServerImpl {
    private static final int MAX_CONTENT_LENGTH = 16 * 1024 * 1024;
    private static final int WORKER_THREADS = 2;
    private static final int BUSINESS_THREADS = 4;

    private Thread mServerThread = null;
    private volatile Channel mServerChannel = null;
    private final int PORT;
    private final String HOST;
    private final List<CommandHandler> mHandlersList = new ArrayList<>();

    public HttpServerImpl(String host, int port) {
        this.HOST = host;
        this.PORT = port;
    }

    public int getPort() {
        return PORT;
    }

    public String getHost() {
        return HOST;
    }

    public void addHandler(CommandHandler handler) {
        mHandlersList.add(handler);
    }

    public void startServer() {
        if (mServerThread != null) {
            throw new IllegalStateException("Server is already running");
        }
        mServerThread = new Thread(this::runServer, "Py2niumHttpServer");
        mServerThread.start();
    }

    public void stopServer() {
        Thread thread = mServerThread;
        mServerThread = null;
        Channel channel = mServerChannel;
        if (channel != null) {
            channel.close();
        }
        if (thread != null) {
            thread.interrupt();
        }
    }

    public boolean isAlive() {
        Thread thread = mServerThread;
        return thread != null && thread.isAlive();
    }

    private void runServer() {
        EventLoopGroup bossGroup = new NioEventLoopGroup(1);
        EventLoopGroup workerGroup = new NioEventLoopGroup(WORKER_THREADS);
        EventExecutorGroup businessGroup = new DefaultEventExecutorGroup(BUSINESS_THREADS);
        final HttpHandlerImpl sharedHandler = new HttpHandlerImpl(mHandlersList);
        try {
            ServerBootstrap serverBootstrap = new ServerBootstrap();
            serverBootstrap.group(bossGroup, workerGroup)
                    .channel(NioServerSocketChannel.class)
                    .option(ChannelOption.SO_BACKLOG, 128)
                    .option(ChannelOption.SO_REUSEADDR, true)
                    .childOption(ChannelOption.TCP_NODELAY, true)
                    .childOption(ChannelOption.SO_KEEPALIVE, true)
                    .childHandler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel ch) {
                            ch.pipeline().addLast("codec", new HttpServerCodec());
                            ch.pipeline().addLast("aggregator", new HttpObjectAggregator(MAX_CONTENT_LENGTH));
                            ch.pipeline().addLast(businessGroup, "handler", sharedHandler);
                        }
                    });

            Channel channel = serverBootstrap.bind(HOST, PORT).sync().channel();
            mServerChannel = channel;
            channel.closeFuture().sync();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            mServerChannel = null;
            businessGroup.shutdownGracefully();
            workerGroup.shutdownGracefully();
            bossGroup.shutdownGracefully();
        }
    }
}
