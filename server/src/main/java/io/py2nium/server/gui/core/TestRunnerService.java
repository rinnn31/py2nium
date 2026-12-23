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

import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import javax.net.ssl.SSLHandshakeException;

import io.github.muntashirakon.adb.AdbAuthenticationFailedException;
import io.github.muntashirakon.adb.AdbConnection;
import io.github.muntashirakon.adb.AdbPairingRequiredException;
import io.py2nium.server.gui.SettingsActivity;
import io.py2nium.server.gui.utils.Common;

public class TestRunnerService extends Service {
    public static final int AUTO_METHOD = 0;
    public static final int ADB_METHOD = 1;
    public static final int ROOT_METHOD = 2;

    public static final String EXTRA_METHOD = "method";
    public static final String EXTRA_ADB_PORT = "adbPort";
    public static final String EXTRA_PAIR_PORT = "pairPort";
    public static final String EXTRA_PAIR_CODE = "pairCode";
    public static final String EXTRA_SU_BINARY_PATH = "suBinaryPath";
    public static final String EXTRA_SERVER_PORT = "serverPort";
    public static final String EXTRA_FROM_UI = "fromUi";
    public static final String EXTRA_SESSION_ID = "sessionId";

    public static final String ACTION_CANCEL_START = "io.py2nium.server.action.CANCEL_START";
    public static final String STOP_ACTION = "io.py2nium.server.action.STOP";

    private static final String TAG = "Py2niumRunnerService";
    private static final String LOCAL_HOST = "127.0.0.1";
    private static final int DEFAULT_SERVER_PORT = 8080;
    private static final long AUTO_CONNECT_TIMEOUT_MS = 10_000L;
    private static final long STOP_WAIT_TIMEOUT_MS = 2_500L;
    private static final long FALLBACK_PING_TIMEOUT_MS = 8_000L;
    private static final String INSTR_LOG_PATH = "/data/local/tmp/py2nium_instr.log";

    private ExecutorService mExecutor;
    private ExecutorService mCancelExecutor;
    @Nullable
    private volatile Future<?> mActiveFuture;
    private volatile long mActiveSessionId = 0L;
    @Nullable
    private volatile AdbConnectionManagerImpl mCurrentAdbManager;

    private static final class ProviderResult {
        @Nullable
        final IShellProvider provider;
        @NonNull
        final String errorSummary;
        @Nullable
        final String hint;

        static ProviderResult success(@NonNull IShellProvider provider) {
            return new ProviderResult(provider, "", null);
        }

        static ProviderResult failure(@NonNull String errorSummary, @Nullable String hint) {
            return new ProviderResult(null, errorSummary, hint);
        }

        private ProviderResult(@Nullable IShellProvider provider,
                               @NonNull String errorSummary,
                               @Nullable String hint) {
            this.provider = provider;
            this.errorSummary = errorSummary;
            this.hint = hint;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        mExecutor = Executors.newSingleThreadExecutor();
        mCancelExecutor = Executors.newSingleThreadExecutor();
    }

    @Override
    public void onDestroy() {
        if (mExecutor != null) {
            mExecutor.shutdownNow();
        }
        if (mCancelExecutor != null) {
            mCancelExecutor.shutdownNow();
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        if (ACTION_CANCEL_START.equals(intent.getAction())) {
            handleCancelRequest();
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        if (intent.getExtras() == null) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        final Bundle extras = new Bundle(intent.getExtras());
        final long sessionId = extras.getLong(EXTRA_SESSION_ID, 0L);
        mActiveSessionId = sessionId;
        mActiveFuture = mExecutor.submit(() -> {
            try {
                startServer(extras);
            } finally {
                if (mActiveSessionId == sessionId) {
                    mActiveFuture = null;
                }
                stopSelf(startId);
            }
        });
        return START_NOT_STICKY;
    }

    private void handleCancelRequest() {
        long sessionId = mActiveSessionId;
        if (sessionId > 0L) {
            ServerStartTracker.getInstance().cancelSession(sessionId);
        }
        Future<?> future = mActiveFuture;
        if (future != null) {
            future.cancel(true);
            mActiveFuture = null;
        }
        final AdbConnectionManagerImpl manager = mCurrentAdbManager;
        if (manager != null && mCancelExecutor != null && !mCancelExecutor.isShutdown()) {
            mCancelExecutor.execute(() -> {
                try {
                    manager.disconnect();
                } catch (Exception ignored) {
                }
            });
        }
    }

    private void startServer(@NonNull Bundle bundle) {
        SharedPreferences prefs = getSharedPreferences(SettingsActivity.SETTINGS_NAME, MODE_PRIVATE);
        int method = bundle.getInt(EXTRA_METHOD, AUTO_METHOD);
        int serverPort = resolveServerPort(bundle, prefs);
        boolean fromUi = bundle.getBoolean(EXTRA_FROM_UI, false);
        long sessionId = bundle.getLong(EXTRA_SESSION_ID, 0L);

        ServerStartTracker tracker = ServerStartTracker.getInstance();
        if (fromUi && sessionId <= 0L) {
            sessionId = tracker.startSession(methodLabel(method), serverPort);
            mActiveSessionId = sessionId;
        }

        if (isCancelled(fromUi, sessionId)) {
            return;
        }

        // Step 1: Stop existing server only if it appears to be running
        stopExistingServerIfRunning(serverPort, fromUi, sessionId);
        if (isCancelled(fromUi, sessionId)) {
            return;
        }

        // Step 2: Acquire shell provider (ADB / Root / Auto)
        ProviderResult providerResult = getShellProvider(bundle, method, fromUi, sessionId);
        if (isCancelled(fromUi, sessionId)) {
            return;
        }
        if (providerResult.provider == null) {
            fail(fromUi, sessionId, providerResult.errorSummary, providerResult.hint);
            return;
        }
        IShellProvider provider = providerResult.provider;

        // Step 3: Verify shell privilege and instrumentation package
        updateStep(fromUi, sessionId, "Checking instrumentation package...",
                "Running: pm list instrumentation io.py2nium.server");
        String instrOutput;
        try {
            instrOutput = provider.exec("pm list instrumentation io.py2nium.server");
        } catch (IOException e) {
            if (isCancelled(fromUi, sessionId)) {
                return;
            }
            fail(fromUi, sessionId,
                    "Failed to execute shell command: " + formatException(e),
                    "Verify the shell connection is still active and has permission to run 'pm'.");
            return;
        }

        if (!instrOutput.isEmpty()) {
            appendLog(fromUi, sessionId, instrOutput);
        }
        if (!instrOutput.contains("io.py2nium.server.test")) {
            fail(fromUi, sessionId,
                    "Py2nium instrumentation APK (io.py2nium.server.test) not found.",
                    instrOutput.isEmpty()
                            ? "Install the androidTest APK on this device before starting the server."
                            : "Output: " + instrOutput);
            return;
        }
        appendLog(fromUi, sessionId, "✓ Instrumentation package verified");

        if (isCancelled(fromUi, sessionId)) {
            return;
        }

        // Step 4: Launch instrumentation server
        updateStep(fromUi, sessionId, "Starting Py2nium server on port " + serverPort + "...",
                "Launching instrumentation server on " + LOCAL_HOST + ":" + serverPort + "...");

        if (fromUi) {
            // Must commit synchronously before am instrument terminates this process
            tracker.savePendingHandoff(getApplicationContext(), sessionId);
        }

        String command;
        if (fromUi) {
            // Keep the outer adb shell PTY open briefly so nohup can detach before adbd sends SIGHUP.
            command = String.format(
                    Locale.US,
                    "rm -f %s; nohup sh -c 'am instrument -w -e port %d "
                            + "io.py2nium.server.test/androidx.test.runner.AndroidJUnitRunner "
                            + "</dev/null >%s 2>&1 & sleep 2; "
                            + "am start -n io.py2nium.server/.gui.Py2niumApp "
                            + "--ez show_start_result true --el start_session_id %d "
                            + "</dev/null >/dev/null 2>&1' </dev/null >/dev/null 2>&1 & sleep 1",
                    INSTR_LOG_PATH, serverPort, INSTR_LOG_PATH, sessionId
            );
        } else {
            command = String.format(
                    Locale.US,
                    "nohup am instrument -w -e port %d "
                            + "io.py2nium.server.test/androidx.test.runner.AndroidJUnitRunner "
                            + "</dev/null >/dev/null 2>&1 & sleep 1",
                    serverPort
            );
        }

        try {
            String launchOutput = provider.exec(command);
            if (!launchOutput.isEmpty()) {
                appendLog(fromUi, sessionId, launchOutput);
            }
        } catch (IOException e) {
            if (fromUi) {
                tracker.clearPendingHandoff(getApplicationContext());
            }
            if (isCancelled(fromUi, sessionId)) {
                return;
            }
            fail(fromUi, sessionId,
                    "Failed to launch server command: " + formatException(e),
                    "Check shell connection and retry.");
            return;
        }

        if (!fromUi) {
            Log.i(TAG, "Server launch command dispatched for port " + serverPort);
            return;
        }

        // Step 5: Fallback verification in case this process survived am instrument
        updateStep(true, sessionId, "Verifying server on " + LOCAL_HOST + ":" + serverPort + "...",
                "Waiting for /py2nium/ping response...");
        long deadline = SystemClock.elapsedRealtime() + FALLBACK_PING_TIMEOUT_MS;
        while (SystemClock.elapsedRealtime() < deadline) {
            if (isCancelled(true, sessionId)) {
                tracker.clearPendingHandoff(getApplicationContext());
                return;
            }
            if (Common.pingServer(LOCAL_HOST, serverPort, 500)) {
                tracker.clearPendingHandoff(getApplicationContext());
                String msg = "Server is running on " + LOCAL_HOST + ":" + serverPort;
                Log.i(TAG, msg);
                tracker.markSuccess(sessionId, msg);
                return;
            }
            SystemClock.sleep(500);
        }

        tracker.clearPendingHandoff(getApplicationContext());
        String instrLog = "";
        try {
            instrLog = provider.exec("cat " + INSTR_LOG_PATH);
        } catch (IOException ignored) {
        }
        if (!instrLog.isEmpty()) {
            appendLog(true, sessionId, "Instrumentation log:\n" + instrLog);
        }
        fail(true, sessionId,
                "Server did not start on " + LOCAL_HOST + ":" + serverPort + ".",
                instrLog.isEmpty()
                        ? "Check logcat for ServerInstrumentation or Py2niumService errors."
                        : "See instrumentation log above for details.");
    }

    private void stopExistingServerIfRunning(int serverPort, boolean fromUi, long sessionId) {
        boolean running = Common.isRunningUnderTest() || Common.pingServer(LOCAL_HOST, serverPort, 400);
        if (!running) {
            return;
        }
        updateStep(fromUi, sessionId, "Stopping existing server...",
                "Detected running server. Sending STOP broadcast...");
        Intent stopIntent = new Intent(STOP_ACTION);
        stopIntent.setPackage(getPackageName());
        sendBroadcast(stopIntent);

        long deadline = SystemClock.elapsedRealtime() + STOP_WAIT_TIMEOUT_MS;
        while (SystemClock.elapsedRealtime() < deadline) {
            if (isCancelled(fromUi, sessionId)) {
                return;
            }
            if (!Common.pingServer(LOCAL_HOST, serverPort, 250)) {
                appendLog(fromUi, sessionId, "✓ Existing server stopped");
                return;
            }
            SystemClock.sleep(250);
        }
        appendLog(fromUi, sessionId, "Existing server may still be shutting down; continuing...");
    }

    @NonNull
    private ProviderResult getShellProvider(@NonNull Bundle bundle,
                                            int method,
                                            boolean fromUi,
                                            long sessionId) {
        int adbPort = bundle.getInt(EXTRA_ADB_PORT, 0);
        int pairPort = bundle.getInt(EXTRA_PAIR_PORT, 0);
        String pairCode = extractPairCode(bundle);
        String binaryPath = bundle.getString(EXTRA_SU_BINARY_PATH);

        int connectPort = adbPort;
        // Backward compatibility for CLI callers passing --ei adbPort <pairPort> --es pairCode <code>
        if (pairPort <= 0 && !pairCode.isEmpty() && adbPort > 0) {
            pairPort = adbPort;
            connectPort = 0;
        }

        switch (method) {
            case ADB_METHOD:
                return tryGetAdbProvider(connectPort, pairPort, pairCode, fromUi, sessionId);
            case ROOT_METHOD:
                return tryGetRootProvider(binaryPath, fromUi, sessionId);
            case AUTO_METHOD:
                ProviderResult adbResult = tryGetAdbProvider(connectPort, pairPort, pairCode, fromUi, sessionId);
                if (adbResult.provider != null || isCancelled(fromUi, sessionId)) {
                    return adbResult;
                }
                appendLog(fromUi, sessionId, "ADB method failed (" + adbResult.errorSummary + "). Trying Root...");
                ProviderResult rootResult = tryGetRootProvider(binaryPath, fromUi, sessionId);
                if (rootResult.provider != null) {
                    return rootResult;
                }
                return ProviderResult.failure(
                        "Both ADB and Root methods failed.",
                        "ADB: " + adbResult.errorSummary + "\nRoot: " + rootResult.errorSummary
                );
            default:
                return ProviderResult.failure(
                        "Invalid start method: " + method,
                        "Supported methods: 0 (AUTO), 1 (ADB), 2 (ROOT)."
                );
        }
    }

    @NonNull
    private ProviderResult tryGetAdbProvider(int connectPort,
                                             int pairPort,
                                             @NonNull String pairCode,
                                             boolean fromUi,
                                             long sessionId) {
        updateStep(fromUi, sessionId, "Loading ADB credentials...", "Initializing ADB connection manager...");

        AdbConnectionManagerImpl connectionManager;
        try {
            connectionManager = AdbConnectionManagerImpl.getInstance(getApplicationContext());
            mCurrentAdbManager = connectionManager;
            connectionManager.setHostAddress(LOCAL_HOST);
        } catch (Exception e) {
            Log.e(TAG, "Failed to initialize ADB keys", e);
            return ProviderResult.failure(
                    "Failed to initialize ADB RSA keys: " + formatException(e),
                    "Try clearing app data and retrying."
            );
        }

        boolean didPair = false;
        if (!pairCode.isEmpty()) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                return ProviderResult.failure(
                        "Wireless debugging pairing requires Android 11 (API 30) or higher.",
                        "Run 'adb tcpip 5555' via USB and connect using port 5555."
                );
            }
            if (pairPort < 1 || pairPort > 65535) {
                return ProviderResult.failure(
                        "Invalid pairing port: " + pairPort,
                        "Enter the port shown in 'Pair device with pairing code'."
                );
            }

            updateStep(fromUi, sessionId, "Pairing with ADB (" + LOCAL_HOST + ":" + pairPort + ")...",
                    "Pairing with " + LOCAL_HOST + ":" + pairPort + "...");
            try {
                boolean paired = connectionManager.pair(LOCAL_HOST, pairPort, pairCode);
                if (!paired) {
                    return ProviderResult.failure(
                            "ADB pairing was rejected by adbd.",
                            "Ensure the pairing code is still valid and the 'Pair device with pairing code' dialog is open."
                    );
                }
                didPair = true;
                appendLog(fromUi, sessionId, "✓ Paired successfully");
            } catch (Exception e) {
                Log.e(TAG, "Failed to pair with adbd", e);
                if (isCancelled(fromUi, sessionId)) {
                    return ProviderResult.failure("Cancelled by user", null);
                }
                return mapPairException(e, pairPort);
            }
        }

        if (isCancelled(fromUi, sessionId)) {
            return ProviderResult.failure("Cancelled by user", null);
        }

        // Always clear any stale socket before attempting a fresh connection
        try {
            connectionManager.disconnect();
        } catch (Exception ignored) {
        }

        boolean connected;
        if (connectPort > 0) {
            if (connectPort > 65535) {
                return ProviderResult.failure(
                        "Invalid ADB connect port: " + connectPort,
                        "Port must be between 1 and 65535."
                );
            }
            updateStep(fromUi, sessionId, "Connecting to ADB (" + LOCAL_HOST + ":" + connectPort + ")...",
                    "Connecting to ADB at " + LOCAL_HOST + ":" + connectPort + "...");
            try {
                connected = connectionManager.connect(LOCAL_HOST, connectPort);
            } catch (Exception e) {
                Log.e(TAG, "Failed to connect to adbd on port " + connectPort, e);
                if (isCancelled(fromUi, sessionId)) {
                    return ProviderResult.failure("Cancelled by user", null);
                }
                return mapConnectException(e, connectPort, didPair);
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            updateStep(fromUi, sessionId, "Auto-discovering ADB wireless port...",
                    "Searching for local ADB service via mDNS (timeout 10s)...");
            int discoveredPort = 0;
            try {
                AdbMdnsDiscovery.Endpoint endpoint = AdbMdnsDiscovery.discover(
                        getApplicationContext(),
                        didPair,
                        AUTO_CONNECT_TIMEOUT_MS,
                        msg -> appendLog(fromUi, sessionId, msg)
                );
                if (endpoint == null) {
                    if (isCancelled(fromUi, sessionId)) {
                        return ProviderResult.failure("Cancelled by user", null);
                    }
                    return ProviderResult.failure(
                            didPair
                                    ? "Pairing succeeded, but auto-detecting the connect port timed out."
                                    : "Timed out auto-discovering ADB port.",
                            didPair
                                    ? "Uncheck 'Pair device first' and enter the port shown under Wireless debugging → IP address & Port."
                                    : "Ensure Wireless debugging is enabled and enter the port shown under Wireless debugging → IP address & Port."
                    );
                }
                discoveredPort = endpoint.port;
                appendLog(fromUi, sessionId,
                        "✓ Discovered ADB service " + endpoint.serviceName + " at " + endpoint.host + ":" + endpoint.port);
                updateStep(fromUi, sessionId,
                        "Connecting to ADB (" + endpoint.host + ":" + endpoint.port + ")...",
                        "Connecting to ADB at " + endpoint.host + ":" + endpoint.port + "...");
                connected = connectionManager.connect(endpoint.host, endpoint.port);
            } catch (Exception e) {
                Log.e(TAG, "Failed to auto-connect to adbd", e);
                if (isCancelled(fromUi, sessionId)) {
                    return ProviderResult.failure("Cancelled by user", null);
                }
                return mapConnectException(e, discoveredPort, didPair);
            }
        } else {
            return ProviderResult.failure(
                    "ADB port is required on Android 10 and earlier.",
                    "Run 'adb tcpip 5555' via USB first, then enter port 5555."
            );
        }

        AdbConnection adbConnection = connectionManager.getAdbConnection();
        if (!connected || !connectionManager.isConnected() || adbConnection == null) {
            if (didPair && connectPort <= 0) {
                return ProviderResult.failure(
                        "Pairing succeeded, but auto-detecting the connect port failed.",
                        "Uncheck 'Pair device first' and enter the port shown under Wireless debugging → IP address & Port."
                );
            }
            return ProviderResult.failure(
                    "Failed to establish ADB connection.",
                    connectPort > 0
                            ? "Accept any 'Allow USB debugging?' prompt on screen, or verify port " + connectPort + "."
                            : "Verify Wireless debugging is enabled and enter the connect port manually."
            );
        }

        appendLog(fromUi, sessionId, "✓ Connected to adbd");
        return ProviderResult.success(new AdbShellProvider(adbConnection));
    }

    @NonNull
    private ProviderResult mapPairException(@NonNull Exception e, int pairPort) {
        if (e instanceof InterruptedException) {
            Thread.currentThread().interrupt();
            return ProviderResult.failure("Pairing was interrupted.", "Retry pairing while keeping the screen open.");
        }
        if (e instanceof SSLHandshakeException || hasCause(e, EOFException.class)) {
            return ProviderResult.failure(
                    "TLS handshake closed by adbd during pairing.",
                    "Ensure you entered the Pairing Port from 'Pair device with pairing code' (NOT the connect port or 5555)."
            );
        }
        if (e instanceof ConnectException) {
            return ProviderResult.failure(
                    "Connection refused on pairing port " + pairPort + ".",
                    "Keep the 'Pair device with pairing code' dialog open while pairing."
            );
        }
        if (e instanceof SocketTimeoutException) {
            return ProviderResult.failure(
                    "Timed out connecting to pairing port " + pairPort + ".",
                    "Verify the pairing port and ensure the pairing dialog is still open."
            );
        }
        return ProviderResult.failure(
                "Pairing failed: " + formatException(e),
                "Verify the pairing port and 6-digit pairing code from Wireless debugging."
        );
    }

    @NonNull
    private ProviderResult mapConnectException(@NonNull Exception e, int connectPort, boolean didPair) {
        if (e instanceof AdbPairingRequiredException) {
            return ProviderResult.failure(
                    "Device requires Wireless debugging pairing first.",
                    "Check 'Pair device first' and enter the pairing port & 6-digit code from Wireless debugging."
            );
        }
        if (e instanceof AdbAuthenticationFailedException) {
            return ProviderResult.failure(
                    "ADB authentication rejected by adbd.",
                    "Pair the device again or accept the USB debugging authorization prompt."
            );
        }
        if (e instanceof InterruptedException) {
            String msg = e.getMessage();
            if (msg != null && msg.toLowerCase(Locale.US).contains("timed out")) {
                return ProviderResult.failure(
                        didPair
                                ? "Pairing succeeded, but auto-detecting the connect port timed out."
                                : "Timed out auto-discovering ADB port.",
                        didPair
                                ? "Uncheck 'Pair device first' and enter the port shown under Wireless debugging → IP address & Port."
                                : "Ensure Wireless debugging is enabled and enter the port shown under Wireless debugging → IP address & Port."
                );
            }
            Thread.currentThread().interrupt();
            return ProviderResult.failure("ADB connection was interrupted.", null);
        }
        if (e instanceof SSLHandshakeException || hasCause(e, EOFException.class)) {
            return ProviderResult.failure(
                    "TLS handshake failed while connecting to adbd.",
                    "Make sure you entered the main Wireless debugging connect port (not the pairing port), and pair the device first."
            );
        }
        if (e instanceof ConnectException) {
            return ProviderResult.failure(
                    connectPort > 0
                            ? "Connection refused on port " + connectPort + "."
                            : "Could not connect to ADB daemon.",
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                            ? "Enable Wireless debugging and verify the port under IP address & Port, or run 'adb tcpip 5555' via USB."
                            : "Enable USB debugging and run 'adb tcpip 5555' from a computer first."
            );
        }
        if (e instanceof SocketTimeoutException) {
            return ProviderResult.failure(
                    "Timed out connecting to ADB daemon.",
                    "Accept any 'Allow USB debugging?' prompt on screen, or verify the port number."
            );
        }
        if (connectPort <= 0 && didPair) {
            return ProviderResult.failure(
                    "Pairing succeeded, but auto-connecting failed: " + formatException(e),
                    "Uncheck 'Pair device first' and enter the port shown under Wireless debugging → IP address & Port."
            );
        }
        return ProviderResult.failure(
                "Failed to connect to ADB: " + formatException(e),
                connectPort <= 0
                        ? "Enter the ADB port manually from Wireless debugging → IP address & Port."
                        : "Verify Wireless debugging / ADB TCP is enabled on port " + connectPort + "."
        );
    }

    @NonNull
    private ProviderResult tryGetRootProvider(@Nullable String configuredPath,
                                              boolean fromUi,
                                              long sessionId) {
        updateStep(fromUi, sessionId, "Checking root binary...", "Looking for su binary...");
        String suPath = configuredPath != null ? configuredPath.trim() : "";
        if (suPath.isEmpty()) {
            suPath = Common.findSuBinary();
        }
        if (suPath == null || suPath.isEmpty() || !Common.isBinaryExist(suPath)) {
            return ProviderResult.failure(
                    "Root binary (su) not found.",
                    "Ensure your device is rooted or specify a valid su binary path in Settings."
            );
        }
        appendLog(fromUi, sessionId, "✓ Using su binary: " + suPath);
        return ProviderResult.success(new RuntimeShellProvider(suPath));
    }

    private int resolveServerPort(@NonNull Bundle bundle, @NonNull SharedPreferences prefs) {
        int port = bundle.getInt(EXTRA_SERVER_PORT, -1);
        if (port >= 1 && port <= 65535) {
            return port;
        }
        int savedPort = prefs.getInt("serverPort", DEFAULT_SERVER_PORT);
        return (savedPort >= 1 && savedPort <= 65535) ? savedPort : DEFAULT_SERVER_PORT;
    }

    @NonNull
    private String extractPairCode(@NonNull Bundle bundle) {
        String code = bundle.getString(EXTRA_PAIR_CODE);
        if (code != null && !code.trim().isEmpty()) {
            return code.trim();
        }
        Object legacy = bundle.get("pairingCode");
        if (legacy != null) {
            return String.valueOf(legacy).trim();
        }
        return "";
    }

    @NonNull
    private static String methodLabel(int method) {
        switch (method) {
            case ADB_METHOD:
                return "ADB";
            case ROOT_METHOD:
                return "Root";
            default:
                return "Auto";
        }
    }

    private void updateStep(boolean fromUi, long sessionId, @NonNull String stepTitle, @NonNull String logLine) {
        Log.i(TAG, logLine);
        if (fromUi && sessionId > 0L) {
            ServerStartTracker.getInstance().updateStep(sessionId, stepTitle, logLine);
        }
    }

    private void appendLog(boolean fromUi, long sessionId, @NonNull String logLine) {
        Log.i(TAG, logLine);
        if (fromUi && sessionId > 0L) {
            ServerStartTracker.getInstance().appendLog(sessionId, logLine);
        }
    }

    private void fail(boolean fromUi, long sessionId, @NonNull String errorSummary, @Nullable String hint) {
        Log.e(TAG, errorSummary + (hint != null ? " | Hint: " + hint : ""));
        if (fromUi && sessionId > 0L) {
            ServerStartTracker.getInstance().markFailure(sessionId, errorSummary, hint);
        }
    }

    private boolean isCancelled(boolean fromUi, long sessionId) {
        return Thread.currentThread().isInterrupted()
                || (fromUi && sessionId > 0L && ServerStartTracker.getInstance().isCancelled(sessionId));
    }

    private static boolean hasCause(@NonNull Throwable error, @NonNull Class<? extends Throwable> causeClass) {
        Throwable current = error;
        int depth = 0;
        while (current != null && depth < 8) {
            if (causeClass.isInstance(current)) {
                return true;
            }
            current = current.getCause();
            depth++;
        }
        return false;
    }

    @NonNull
    private static String formatException(@NonNull Throwable error) {
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return error.getClass().getSimpleName();
        }
        return error.getClass().getSimpleName() + ": " + message.trim();
    }
}
