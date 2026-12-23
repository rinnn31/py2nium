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


package io.py2nium.server.gui.core;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import java.io.IOException;
import java.net.BindException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.SocketException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Serialized mDNS discovery helper for local ADB services.
 *
 * <p>Avoids libadb-android's AdbMdns concurrency bug where multiple simultaneous
 * {@link NsdManager#resolveService} calls fail with {@link NsdManager#FAILURE_ALREADY_ACTIVE}
 * (errorCode 3) when Android 11+ retains a stale mDNS entry alongside the live service.
 */
public final class AdbMdnsDiscovery {
    private static final String TAG = "AdbMdnsDiscovery";

    public static final String SERVICE_TYPE_TLS_CONNECT = "_adb-tls-connect._tcp";
    public static final String SERVICE_TYPE_ADB = "_adb._tcp";

    // Matches NsdManager.FAILURE_ALREADY_ACTIVE (3) without requiring Android stubs in JVM unit tests.
    public static final int FAILURE_ALREADY_ACTIVE = 3;

    static final int MAX_RESOLVE_RETRIES = 3;
    static final long RETRY_DELAY_MS = 150L;
    static final long RESOLVE_WATCHDOG_MS = 2_500L;

    public static final class Endpoint {
        @NonNull
        public final String serviceName;
        @NonNull
        public final String serviceType;
        @NonNull
        public final String host;
        public final int port;

        public Endpoint(@NonNull String serviceName,
                        @NonNull String serviceType,
                        @NonNull String host,
                        int port) {
            this.serviceName = serviceName;
            this.serviceType = serviceType;
            this.host = host;
            this.port = port;
        }
    }

    public interface LogSink {
        void log(@NonNull String message);
    }

    @VisibleForTesting
    public interface ResolveEngine<S> {
        void resolve(@NonNull S service,
                     @NonNull String serviceName,
                     @NonNull String serviceType,
                     @NonNull ResolveCallback callback);
    }

    @VisibleForTesting
    public interface ResolveCallback {
        void onResolved(@NonNull String serviceName,
                        @NonNull String serviceType,
                        @Nullable InetAddress host,
                        int port);

        void onFailed(int errorCode);
    }

    @VisibleForTesting
    public interface EndpointChecker {
        boolean isLocalAddress(@NonNull InetAddress address);

        boolean isPortListening(@NonNull InetAddress address, int port);
    }

    @VisibleForTesting
    public interface Cancellable {
        void cancel();
    }

    @VisibleForTesting
    public interface DelayScheduler {
        @NonNull
        Cancellable schedule(@NonNull Runnable task, long delayMs);
    }

    private static final class PendingResolve<S> {
        @NonNull
        final S service;
        @NonNull
        final String serviceName;
        @NonNull
        final String serviceType;
        @NonNull
        final String key;
        final int attempts;

        PendingResolve(@NonNull S service,
                       @NonNull String serviceName,
                       @NonNull String serviceType,
                       @NonNull String key,
                       int attempts) {
            this.service = service;
            this.serviceName = serviceName;
            this.serviceType = serviceType;
            this.key = key;
            this.attempts = attempts;
        }

        PendingResolve<S> nextAttempt() {
            return new PendingResolve<>(service, serviceName, serviceType, key, attempts + 1);
        }
    }

    @VisibleForTesting
    public static final class ResolveCoordinator<S> {
        private final Object mLock = new Object();
        private final ResolveEngine<S> mEngine;
        private final EndpointChecker mChecker;
        private final DelayScheduler mScheduler;
        @Nullable
        private final LogSink mLogSink;
        @Nullable
        private final LogSink mDebugSink;
        private final int mMaxRetries;
        private final long mRetryDelayMs;
        private final long mResolveWatchdogMs;

        private final ArrayDeque<PendingResolve<S>> mQueue = new ArrayDeque<>();
        private final Set<String> mSeenKeys = new HashSet<>();
        private boolean mInFlight;
        private boolean mStopped;
        @Nullable
        private Endpoint mResult;
        private final CountDownLatch mLatch = new CountDownLatch(1);

        public ResolveCoordinator(@NonNull ResolveEngine<S> engine,
                                  @NonNull EndpointChecker checker,
                                  @NonNull DelayScheduler scheduler,
                                  @Nullable LogSink logSink,
                                  @Nullable LogSink debugSink,
                                  int maxRetries,
                                  long retryDelayMs,
                                  long resolveWatchdogMs) {
            mEngine = engine;
            mChecker = checker;
            mScheduler = scheduler;
            mLogSink = logSink;
            mDebugSink = debugSink;
            mMaxRetries = maxRetries;
            mRetryDelayMs = retryDelayMs;
            mResolveWatchdogMs = resolveWatchdogMs;
        }

        public void onServiceFound(@NonNull S service,
                                   @NonNull String serviceName,
                                   @NonNull String serviceType) {
            String key = buildKey(serviceType, serviceName);
            boolean added;
            synchronized (mLock) {
                if (mStopped || mResult != null) {
                    return;
                }
                added = mSeenKeys.add(key);
                if (added) {
                    mQueue.addLast(new PendingResolve<>(service, serviceName, serviceType, key, 0));
                }
            }
            if (added) {
                pumpNext();
            }
        }

        public void onServiceLost(@NonNull String serviceName, @NonNull String serviceType) {
            String key = buildKey(serviceType, serviceName);
            synchronized (mLock) {
                mSeenKeys.remove(key);
            }
        }

        @Nullable
        public Endpoint awaitResult(long timeoutMs) throws InterruptedException {
            if (!mLatch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                return null;
            }
            synchronized (mLock) {
                return mResult;
            }
        }

        public void stop() {
            synchronized (mLock) {
                mStopped = true;
                mQueue.clear();
            }
        }

        private void pumpNext() {
            PendingResolve<S> entry;
            synchronized (mLock) {
                if (mStopped || mResult != null || mInFlight) {
                    return;
                }
                entry = mQueue.pollFirst();
                if (entry == null) {
                    return;
                }
                mInFlight = true;
            }

            AtomicBoolean completed = new AtomicBoolean(false);
            Cancellable watchdog = mScheduler.schedule(() -> {
                if (!completed.compareAndSet(false, true)) {
                    return;
                }
                emitDebug("mDNS resolve timed out for " + entry.serviceName);
                synchronized (mLock) {
                    mInFlight = false;
                }
                pumpNext();
            }, mResolveWatchdogMs);

            ResolveCallback callback = new ResolveCallback() {
                @Override
                public void onResolved(@NonNull String resolvedName,
                                       @NonNull String resolvedType,
                                       @Nullable InetAddress host,
                                       int port) {
                    if (!completed.compareAndSet(false, true)) {
                        return;
                    }
                    watchdog.cancel();

                    if (host == null || port < 1 || port > 65535) {
                        clearInFlightAndPump();
                        return;
                    }

                    if (!mChecker.isLocalAddress(host)) {
                        emitDebug("Ignoring remote mDNS service " + resolvedName
                                + " (" + host.getHostAddress() + ":" + port + ")");
                        clearInFlightAndPump();
                        return;
                    }

                    if (!mChecker.isPortListening(host, port)) {
                        emitLog("Skipping stale mDNS service " + resolvedName
                                + " (" + formatHost(host) + ":" + port + " not listening)");
                        clearInFlightAndPump();
                        return;
                    }

                    Endpoint endpoint = new Endpoint(
                            resolvedName,
                            resolvedType,
                            resolveConnectHost(host),
                            port
                    );
                    boolean won;
                    synchronized (mLock) {
                        mInFlight = false;
                        if (!mStopped && mResult == null) {
                            mResult = endpoint;
                            mStopped = true;
                            mQueue.clear();
                            won = true;
                        } else {
                            won = false;
                        }
                    }
                    if (won) {
                        mLatch.countDown();
                    }
                }

                @Override
                public void onFailed(int errorCode) {
                    if (!completed.compareAndSet(false, true)) {
                        return;
                    }
                    watchdog.cancel();
                    emitDebug("mDNS resolve failed for " + entry.serviceName
                            + " (errorCode=" + errorCode + ")");

                    boolean shouldRetry;
                    synchronized (mLock) {
                        mInFlight = false;
                        shouldRetry = !mStopped
                                && mResult == null
                                && errorCode == FAILURE_ALREADY_ACTIVE
                                && entry.attempts < mMaxRetries;
                    }

                    if (shouldRetry) {
                        PendingResolve<S> retryEntry = entry.nextAttempt();
                        mScheduler.schedule(() -> {
                            boolean enqueued;
                            synchronized (mLock) {
                                if (mStopped || mResult != null) {
                                    enqueued = false;
                                } else {
                                    mQueue.addLast(retryEntry);
                                    enqueued = true;
                                }
                            }
                            if (enqueued) {
                                pumpNext();
                            }
                        }, mRetryDelayMs);
                    }

                    pumpNext();
                }
            };

            try {
                mEngine.resolve(entry.service, entry.serviceName, entry.serviceType, callback);
            } catch (RuntimeException e) {
                if (completed.compareAndSet(false, true)) {
                    watchdog.cancel();
                    emitDebug("mDNS resolve threw for " + entry.serviceName + ": " + e.getMessage());
                    clearInFlightAndPump();
                }
            }
        }

        private void clearInFlightAndPump() {
            synchronized (mLock) {
                mInFlight = false;
            }
            pumpNext();
        }

        private void emitLog(@NonNull String message) {
            if (mLogSink != null) {
                mLogSink.log(message);
            }
        }

        private void emitDebug(@NonNull String message) {
            if (mDebugSink != null) {
                mDebugSink.log(message);
            }
        }
    }

    private static final class DiscoverySession {
        private final NsdManager mNsdManager;
        private final String mServiceType;
        private final NsdManager.DiscoveryListener mListener;
        private final AtomicBoolean mActive = new AtomicBoolean(false);
        private final AtomicBoolean mStopRequested = new AtomicBoolean(false);

        DiscoverySession(@NonNull NsdManager nsdManager,
                         @NonNull String serviceType,
                         @NonNull ResolveCoordinator<NsdServiceInfo> coordinator) {
            mNsdManager = nsdManager;
            mServiceType = serviceType;
            mListener = new NsdManager.DiscoveryListener() {
                @Override
                public void onDiscoveryStarted(String startedType) {
                    mActive.set(true);
                    if (mStopRequested.get()) {
                        stopQuietly();
                    }
                }

                @Override
                public void onStartDiscoveryFailed(String failedType, int errorCode) {
                    mActive.set(false);
                    Log.d(TAG, "mDNS start discovery failed for " + failedType
                            + " (errorCode=" + errorCode + ")");
                }

                @Override
                public void onDiscoveryStopped(String stoppedType) {
                    mActive.set(false);
                }

                @Override
                public void onStopDiscoveryFailed(String failedType, int errorCode) {
                    mActive.set(false);
                    Log.d(TAG, "mDNS stop discovery failed for " + failedType
                            + " (errorCode=" + errorCode + ")");
                }

                @Override
                public void onServiceFound(NsdServiceInfo serviceInfo) {
                    if (serviceInfo == null) {
                        return;
                    }
                    String name = serviceInfo.getServiceName();
                    if (name == null || name.isEmpty()) {
                        return;
                    }
                    String rawType = serviceInfo.getServiceType();
                    String type = (rawType == null || rawType.isEmpty()) ? mServiceType : rawType;
                    coordinator.onServiceFound(serviceInfo, name, type);
                }

                @Override
                public void onServiceLost(NsdServiceInfo serviceInfo) {
                    if (serviceInfo == null) {
                        return;
                    }
                    String name = serviceInfo.getServiceName();
                    if (name == null || name.isEmpty()) {
                        return;
                    }
                    String rawType = serviceInfo.getServiceType();
                    String type = (rawType == null || rawType.isEmpty()) ? mServiceType : rawType;
                    coordinator.onServiceLost(name, type);
                }
            };
        }

        void start() {
            try {
                mNsdManager.discoverServices(mServiceType, NsdManager.PROTOCOL_DNS_SD, mListener);
            } catch (RuntimeException e) {
                mActive.set(false);
                Log.w(TAG, "Failed to start mDNS discovery for " + mServiceType, e);
            }
        }

        void stop() {
            mStopRequested.set(true);
            stopQuietly();
        }

        private void stopQuietly() {
            if (!mActive.compareAndSet(true, false)) {
                return;
            }
            try {
                mNsdManager.stopServiceDiscovery(mListener);
            } catch (RuntimeException e) {
                Log.d(TAG, "Ignoring mDNS stop error for " + mServiceType + ": " + e.getMessage());
            }
        }
    }

    private AdbMdnsDiscovery() {
    }

    @Nullable
    public static Endpoint discover(@NonNull Context context,
                                    boolean tlsOnly,
                                    long timeoutMs,
                                    @Nullable LogSink logSink) throws InterruptedException {
        NsdManager nsdManager = (NsdManager) context.getApplicationContext()
                .getSystemService(Context.NSD_SERVICE);
        if (nsdManager == null) {
            return null;
        }

        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "AdbMdnsDiscovery");
            thread.setDaemon(true);
            return thread;
        });

        DelayScheduler delayScheduler = (task, delayMs) -> {
            ScheduledFuture<?> future = scheduler.schedule(task, delayMs, TimeUnit.MILLISECONDS);
            return () -> future.cancel(false);
        };

        ResolveEngine<NsdServiceInfo> resolveEngine = (service, serviceName, serviceType, callback) ->
                resolveServiceCompat(nsdManager, service, serviceName, serviceType, callback);

        EndpointChecker endpointChecker = new EndpointChecker() {
            @Override
            public boolean isLocalAddress(@NonNull InetAddress address) {
                return isLocalDeviceAddress(address);
            }

            @Override
            public boolean isPortListening(@NonNull InetAddress address, int port) {
                return isTcpPortListening(address, port);
            }
        };

        ResolveCoordinator<NsdServiceInfo> coordinator = new ResolveCoordinator<>(
                resolveEngine,
                endpointChecker,
                delayScheduler,
                logSink,
                msg -> Log.d(TAG, msg),
                MAX_RESOLVE_RETRIES,
                RETRY_DELAY_MS,
                RESOLVE_WATCHDOG_MS
        );

        List<DiscoverySession> sessions = new ArrayList<>();
        try {
            DiscoverySession tlsSession = new DiscoverySession(
                    nsdManager, SERVICE_TYPE_TLS_CONNECT, coordinator);
            sessions.add(tlsSession);
            tlsSession.start();

            if (!tlsOnly) {
                DiscoverySession tcpSession = new DiscoverySession(
                        nsdManager, SERVICE_TYPE_ADB, coordinator);
                sessions.add(tcpSession);
                tcpSession.start();
            }

            return coordinator.awaitResult(timeoutMs);
        } finally {
            coordinator.stop();
            for (DiscoverySession session : sessions) {
                session.stop();
            }
            scheduler.shutdownNow();
        }
    }

    @SuppressWarnings("deprecation")
    private static void resolveServiceCompat(@NonNull NsdManager nsdManager,
                                             @NonNull NsdServiceInfo service,
                                             @NonNull String fallbackName,
                                             @NonNull String fallbackType,
                                             @NonNull ResolveCallback callback) {
        nsdManager.resolveService(service, new NsdManager.ResolveListener() {
            @Override
            public void onResolveFailed(NsdServiceInfo serviceInfo, int errorCode) {
                callback.onFailed(errorCode);
            }

            @Override
            public void onServiceResolved(NsdServiceInfo serviceInfo) {
                if (serviceInfo == null) {
                    callback.onResolved(fallbackName, fallbackType, null, -1);
                    return;
                }
                String resolvedName = serviceInfo.getServiceName();
                if (resolvedName == null || resolvedName.isEmpty()) {
                    resolvedName = fallbackName;
                }
                String resolvedType = serviceInfo.getServiceType();
                if (resolvedType == null || resolvedType.isEmpty()) {
                    resolvedType = fallbackType;
                }
                callback.onResolved(resolvedName, resolvedType, serviceInfo.getHost(), serviceInfo.getPort());
            }
        });
    }

    private static boolean isLocalDeviceAddress(@NonNull InetAddress target) {
        if (target.isLoopbackAddress()) {
            return true;
        }
        byte[] targetBytes = target.getAddress();
        try {
            for (NetworkInterface networkInterface : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                for (InetAddress local : Collections.list(networkInterface.getInetAddresses())) {
                    if (Arrays.equals(local.getAddress(), targetBytes)) {
                        return true;
                    }
                }
            }
        } catch (SocketException e) {
            Log.w(TAG, "Failed to enumerate local network interfaces", e);
        }
        return false;
    }

    private static boolean isTcpPortListening(@NonNull InetAddress address, int port) {
        try (ServerSocket socket = new ServerSocket()) {
            socket.setReuseAddress(false);
            socket.bind(new InetSocketAddress(address, port), 1);
            return false;
        } catch (BindException e) {
            return true;
        } catch (IOException e) {
            // Fallback for addresses that cannot be bound directly (e.g. scopeless link-local IPv6).
            try (ServerSocket loopbackSocket = new ServerSocket()) {
                loopbackSocket.setReuseAddress(false);
                loopbackSocket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1);
                return false;
            } catch (BindException loopbackBind) {
                return true;
            } catch (IOException ignored) {
                return false;
            }
        }
    }

    @NonNull
    static String resolveConnectHost(@NonNull InetAddress host) {
        if (host instanceof Inet6Address && host.isLinkLocalAddress()) {
            return "127.0.0.1";
        }
        return formatHost(host);
    }

    @NonNull
    private static String formatHost(@NonNull InetAddress host) {
        String address = host.getHostAddress();
        return (address == null || address.isEmpty()) ? "127.0.0.1" : address;
    }

    @NonNull
    private static String buildKey(@NonNull String serviceType, @NonNull String serviceName) {
        return normalizeServiceType(serviceType) + "|" + serviceName;
    }

    @NonNull
    private static String normalizeServiceType(@NonNull String serviceType) {
        String normalized = serviceType.trim().toLowerCase(Locale.US);
        int start = 0;
        int end = normalized.length();
        while (start < end && normalized.charAt(start) == '.') {
            start++;
        }
        while (end > start && normalized.charAt(end - 1) == '.') {
            end--;
        }
        return normalized.substring(start, end);
    }
}
