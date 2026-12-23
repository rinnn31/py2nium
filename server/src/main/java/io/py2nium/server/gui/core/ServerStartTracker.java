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

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;

public class ServerStartTracker {
    private static final String HANDOFF_PREFS = "Py2niumStartHandoff";
    private static final String KEY_SESSION_ID = "sessionId";
    private static final String KEY_TIMESTAMP = "timestamp";
    private static final String KEY_METHOD_LABEL = "methodLabel";
    private static final String KEY_SERVER_PORT = "serverPort";
    private static final String KEY_LOG_TEXT = "logText";

    public enum Status {
        RUNNING,
        SUCCESS,
        FAILED
    }

    public static final class Snapshot {
        public final long sessionId;
        @NonNull
        public final String methodLabel;
        public final int serverPort;
        @NonNull
        public final Status status;
        @NonNull
        public final String currentStep;
        @NonNull
        public final String logText;
        @NonNull
        public final String resultSummary;
        @Nullable
        public final String resultHint;

        public Snapshot(long sessionId,
                        @NonNull String methodLabel,
                        int serverPort,
                        @NonNull Status status,
                        @NonNull String currentStep,
                        @NonNull String logText,
                        @NonNull String resultSummary,
                        @Nullable String resultHint) {
            this.sessionId = sessionId;
            this.methodLabel = methodLabel;
            this.serverPort = serverPort;
            this.status = status;
            this.currentStep = currentStep;
            this.logText = logText;
            this.resultSummary = resultSummary;
            this.resultHint = resultHint;
        }
    }

    public interface Listener {
        void onStateChanged(@NonNull Snapshot snapshot);
    }

    private static final ServerStartTracker INSTANCE = new ServerStartTracker(createMainExecutor());

    private final Executor mUiDispatcher;
    private final List<Listener> mListeners = new CopyOnWriteArrayList<>();
    private final Object mLock = new Object();

    private long mNextSessionId = System.currentTimeMillis();
    private long mCurrentSessionId = 0L;
    private boolean mCancelled = false;
    private StringBuilder mLogBuilder = new StringBuilder();
    @Nullable
    private Snapshot mCurrentSnapshot = null;

    public static ServerStartTracker getInstance() {
        return INSTANCE;
    }

    @VisibleForTesting
    public ServerStartTracker(@NonNull Executor uiDispatcher) {
        mUiDispatcher = uiDispatcher;
    }

    private static Executor createMainExecutor() {
        return command -> {
            Looper mainLooper = Looper.getMainLooper();
            if (mainLooper == null || Looper.myLooper() == mainLooper) {
                command.run();
            } else {
                new Handler(mainLooper).post(command);
            }
        };
    }

    public void addListener(@NonNull Listener listener) {
        mListeners.add(listener);
        Snapshot snapshot;
        synchronized (mLock) {
            snapshot = mCurrentSnapshot;
        }
        if (snapshot != null) {
            mUiDispatcher.execute(() -> listener.onStateChanged(snapshot));
        }
    }

    public void removeListener(@NonNull Listener listener) {
        mListeners.remove(listener);
    }

    public long startSession(@NonNull String methodLabel, int serverPort) {
        Snapshot snapshot;
        long sessionId;
        synchronized (mLock) {
            sessionId = ++mNextSessionId;
            mCurrentSessionId = sessionId;
            mCancelled = false;
            mLogBuilder = new StringBuilder();
            String step = "Preparing to start server (" + methodLabel + ")...";
            appendFormattedLineLocked(step);
            snapshot = new Snapshot(
                    sessionId,
                    methodLabel,
                    serverPort,
                    Status.RUNNING,
                    step,
                    mLogBuilder.toString(),
                    "",
                    null
            );
            mCurrentSnapshot = snapshot;
        }
        notifyListeners(snapshot);
        return sessionId;
    }

    public void updateStep(long sessionId, @NonNull String stepTitle, @Nullable String logLine) {
        Snapshot snapshot;
        synchronized (mLock) {
            if (!isSessionActiveLocked(sessionId)) {
                return;
            }
            if (logLine != null && !logLine.trim().isEmpty()) {
                appendFormattedLineLocked(logLine);
            }
            snapshot = new Snapshot(
                    mCurrentSnapshot.sessionId,
                    mCurrentSnapshot.methodLabel,
                    mCurrentSnapshot.serverPort,
                    Status.RUNNING,
                    stepTitle,
                    mLogBuilder.toString(),
                    "",
                    null
            );
            mCurrentSnapshot = snapshot;
        }
        notifyListeners(snapshot);
    }

    public void appendLog(long sessionId, @NonNull String logLine) {
        if (logLine.trim().isEmpty()) {
            return;
        }
        Snapshot snapshot;
        synchronized (mLock) {
            if (!isSessionActiveLocked(sessionId)) {
                return;
            }
            appendFormattedLineLocked(logLine);
            snapshot = new Snapshot(
                    mCurrentSnapshot.sessionId,
                    mCurrentSnapshot.methodLabel,
                    mCurrentSnapshot.serverPort,
                    mCurrentSnapshot.status,
                    mCurrentSnapshot.currentStep,
                    mLogBuilder.toString(),
                    mCurrentSnapshot.resultSummary,
                    mCurrentSnapshot.resultHint
            );
            mCurrentSnapshot = snapshot;
        }
        notifyListeners(snapshot);
    }

    public void markSuccess(long sessionId, @NonNull String resultSummary) {
        Snapshot snapshot;
        synchronized (mLock) {
            if (!isSessionActiveLocked(sessionId)) {
                return;
            }
            appendFormattedLineLocked("✓ " + resultSummary);
            snapshot = new Snapshot(
                    mCurrentSnapshot.sessionId,
                    mCurrentSnapshot.methodLabel,
                    mCurrentSnapshot.serverPort,
                    Status.SUCCESS,
                    "Server started",
                    mLogBuilder.toString(),
                    resultSummary,
                    null
            );
            mCurrentSnapshot = snapshot;
        }
        notifyListeners(snapshot);
    }

    public void markFailure(long sessionId, @NonNull String errorSummary, @Nullable String hint) {
        Snapshot snapshot;
        synchronized (mLock) {
            if (!isSessionActiveLocked(sessionId)) {
                return;
            }
            appendFormattedLineLocked("✗ " + errorSummary);
            if (hint != null && !hint.trim().isEmpty()) {
                appendFormattedLineLocked("Hint: " + hint);
            }
            snapshot = new Snapshot(
                    mCurrentSnapshot.sessionId,
                    mCurrentSnapshot.methodLabel,
                    mCurrentSnapshot.serverPort,
                    Status.FAILED,
                    "Failed to start server",
                    mLogBuilder.toString(),
                    errorSummary,
                    hint
            );
            mCurrentSnapshot = snapshot;
        }
        notifyListeners(snapshot);
    }

    public void cancelSession(long sessionId) {
        Snapshot snapshot;
        synchronized (mLock) {
            if (mCurrentSnapshot == null || mCurrentSessionId != sessionId || mCurrentSnapshot.status != Status.RUNNING) {
                return;
            }
            mCancelled = true;
            appendFormattedLineLocked("✗ Cancelled by user");
            snapshot = new Snapshot(
                    mCurrentSnapshot.sessionId,
                    mCurrentSnapshot.methodLabel,
                    mCurrentSnapshot.serverPort,
                    Status.FAILED,
                    "Cancelled",
                    mLogBuilder.toString(),
                    "Cancelled by user",
                    null
            );
            mCurrentSnapshot = snapshot;
        }
        notifyListeners(snapshot);
    }

    public boolean isCancelled(long sessionId) {
        synchronized (mLock) {
            return mCancelled || sessionId != mCurrentSessionId;
        }
    }

    @Nullable
    public Snapshot getCurrentSnapshot() {
        synchronized (mLock) {
            return mCurrentSnapshot;
        }
    }

    public void clearSession() {
        synchronized (mLock) {
            if (mCurrentSnapshot != null && mCurrentSnapshot.status == Status.RUNNING) {
                return;
            }
            mCurrentSnapshot = null;
            mCurrentSessionId = 0L;
            mCancelled = false;
            mLogBuilder = new StringBuilder();
        }
    }

    @SuppressLint("ApplySharedPref")
    public void savePendingHandoff(@NonNull Context context, long sessionId) {
        Snapshot snapshot;
        synchronized (mLock) {
            if (mCurrentSnapshot == null || mCurrentSessionId != sessionId) {
                return;
            }
            snapshot = mCurrentSnapshot;
        }
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(HANDOFF_PREFS, Context.MODE_PRIVATE);
        prefs.edit()
                .putLong(KEY_SESSION_ID, snapshot.sessionId)
                .putLong(KEY_TIMESTAMP, System.currentTimeMillis())
                .putString(KEY_METHOD_LABEL, snapshot.methodLabel)
                .putInt(KEY_SERVER_PORT, snapshot.serverPort)
                .putString(KEY_LOG_TEXT, snapshot.logText)
                .commit();
    }

    @SuppressLint("ApplySharedPref")
    public void clearPendingHandoff(@NonNull Context context) {
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(HANDOFF_PREFS, Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
    }

    @SuppressLint("ApplySharedPref")
    @Nullable
    public Snapshot consumePendingHandoff(@NonNull Context context, long maxAgeMs) {
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(HANDOFF_PREFS, Context.MODE_PRIVATE);
        long sessionId = prefs.getLong(KEY_SESSION_ID, 0L);
        if (sessionId <= 0L) {
            return null;
        }
        long timestamp = prefs.getLong(KEY_TIMESTAMP, 0L);
        String methodLabel = prefs.getString(KEY_METHOD_LABEL, "ADB");
        int serverPort = prefs.getInt(KEY_SERVER_PORT, 8080);
        String logText = prefs.getString(KEY_LOG_TEXT, "");
        prefs.edit().clear().commit();

        long age = System.currentTimeMillis() - timestamp;
        if (age < -5000L || age > maxAgeMs || serverPort < 1 || serverPort > 65535) {
            return null;
        }

        Snapshot snapshot;
        synchronized (mLock) {
            if (sessionId > mNextSessionId) {
                mNextSessionId = sessionId;
            }
            mCurrentSessionId = sessionId;
            mCancelled = false;
            mLogBuilder = new StringBuilder(logText != null ? logText : "");
            String verifyStep = "Verifying server on 127.0.0.1:" + serverPort + "...";
            appendFormattedLineLocked(verifyStep);
            snapshot = new Snapshot(
                    sessionId,
                    methodLabel != null ? methodLabel : "ADB",
                    serverPort,
                    Status.RUNNING,
                    verifyStep,
                    mLogBuilder.toString(),
                    "",
                    null
            );
            mCurrentSnapshot = snapshot;
        }
        notifyListeners(snapshot);
        return snapshot;
    }

    private boolean isSessionActiveLocked(long sessionId) {
        return mCurrentSnapshot != null
                && mCurrentSessionId == sessionId
                && !mCancelled
                && mCurrentSnapshot.status == Status.RUNNING;
    }

    private void appendFormattedLineLocked(@NonNull String line) {
        if (mLogBuilder.length() > 0) {
            mLogBuilder.append('\n');
        }
        String timestamp = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        mLogBuilder.append('[').append(timestamp).append("] ").append(line);
    }

    private void notifyListeners(@NonNull Snapshot snapshot) {
        mUiDispatcher.execute(() -> {
            for (Listener listener : mListeners) {
                listener.onStateChanged(snapshot);
            }
        });
    }
}
