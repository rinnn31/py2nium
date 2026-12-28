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


package io.py2nium.server.gui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.core.widget.NestedScrollView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.google.android.material.textfield.TextInputLayout;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.py2nium.server.R;
import io.py2nium.server.gui.core.ServerStartTracker;
import io.py2nium.server.gui.core.TestRunnerService;
import io.py2nium.server.gui.utils.Common;

public class Py2niumApp extends AppCompatActivity {
    private static final String EXTRA_SHOW_START_RESULT = "show_start_result";
    private static final String EXTRA_START_SESSION_ID = "start_session_id";
    private static final long HANDOFF_MAX_AGE_MS = 30_000L;
    private static final long HANDOFF_VERIFY_TIMEOUT_MS = 10_000L;
    private static final int DEFAULT_SERVER_PORT = 8080;
    private static final int DEFAULT_ADB_PORT = 5555;

    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor();
    private final ServerStartTracker.Listener mTrackerListener = this::renderProgressDialog;

    private MaterialCardView mServerStatusCard;
    private MaterialCardView mStatusIconBadge;
    private ImageView mStatusIcon;
    private TextView mStatusTitle;
    private TextView mStatusSubtitle;
    private MaterialButton mStopServerBtn;
    private TextView mStatEndpointValue;
    private TextView mStatSystemValue;
    private MaterialButton mAdbConnectBtn;
    private MaterialButton mRootConnectBtn;

    @Nullable
    private AlertDialog mProgressDialog;
    private CircularProgressIndicator mDialogProgress;
    private MaterialCardView mDialogStatusBadge;
    private ImageView mDialogStatusIcon;
    private TextView mDialogTitle;
    private TextView mDialogSubtitle;
    private MaterialCardView mDialogResultBanner;
    private TextView mDialogResultText;
    private NestedScrollView mDialogLogScroll;
    private TextView mDialogLogText;
    private MaterialButton mDialogCopyBtn;
    private MaterialButton mDialogActionBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.application_layout);

        initUI();
        checkPy2niumServerExist();
        handleStartResultIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleStartResultIntent(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        ServerStartTracker.getInstance().addListener(mTrackerListener);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshDashboardStats();
        updateServiceStatusCard(Common.isRunningUnderTest());
    }

    @Override
    protected void onStop() {
        ServerStartTracker.getInstance().removeListener(mTrackerListener);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (mProgressDialog != null && mProgressDialog.isShowing()) {
            mProgressDialog.dismiss();
        }
        mProgressDialog = null;
        mExecutor.shutdownNow();
        super.onDestroy();
    }

    private void initUI() {
        mServerStatusCard = findViewById(R.id.serverStatusCard);
        mStatusIconBadge = findViewById(R.id.statusIconBadge);
        mStatusIcon = findViewById(R.id.statusIcon);
        mStatusTitle = findViewById(R.id.statusTitle);
        mStatusSubtitle = findViewById(R.id.statusSubtitle);
        mStopServerBtn = findViewById(R.id.stopServerBtn);
        mStatEndpointValue = findViewById(R.id.statEndpointValue);
        mStatSystemValue = findViewById(R.id.statSystemValue);
        mAdbConnectBtn = findViewById(R.id.adbConnectBtn);
        mRootConnectBtn = findViewById(R.id.rootConnectBtn);

        findViewById(R.id.settingBtn).setOnClickListener(this::onSettingBtn_click);
        findViewById(R.id.endpointStatCard).setOnClickListener(this::onSettingBtn_click);

        findViewById(R.id.projectLinkRow).setOnClickListener(v -> {
            Intent browserIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.github_repo_url)));
            Intent chooser = Intent.createChooser(browserIntent, "Open with");
            startActivity(chooser);
        });

        mAdbConnectBtn.setOnClickListener(v -> showAdbConnectionDialog());
        mRootConnectBtn.setOnClickListener(v -> startByRoot());

        View.OnClickListener stopClickListener = v -> {
            if (!Common.isRunningUnderTest()) {
                return;
            }
            showStopServerDialog();
        };
        mServerStatusCard.setOnClickListener(stopClickListener);
        mStopServerBtn.setOnClickListener(stopClickListener);

        mStatSystemValue.setText("Android " + Build.VERSION.RELEASE + " · API " + Build.VERSION.SDK_INT);
        refreshDashboardStats();
        updateServiceStatusCard(Common.isRunningUnderTest());
    }

    private void refreshDashboardStats() {
        SharedPreferences prefs = getSharedPreferences(SettingsActivity.SETTINGS_NAME, MODE_PRIVATE);
        int serverPort = getConfiguredServerPort(prefs);
        mStatEndpointValue.setText("127.0.0.1:" + serverPort);
    }

    private void showStopServerDialog() {
        new MaterialAlertDialogBuilder(this, R.style.MaterialAlertDialog_Rounded)
                .setTitle(R.string.stop_server_dialog_title)
                .setMessage(R.string.stop_server_dialog_message)
                .setNegativeButton(R.string.cancel_text, (dialog, which) -> dialog.dismiss())
                .setPositiveButton(R.string.stop_server_text, (dialog, which) -> {
                    Intent intent = new Intent(TestRunnerService.STOP_ACTION);
                    intent.setPackage(getPackageName());
                    sendBroadcast(intent);
                    dialog.dismiss();
                })
                .show();
    }

    private void updateServiceStatusCard(boolean isRunning) {
        SharedPreferences prefs = getSharedPreferences(SettingsActivity.SETTINGS_NAME, MODE_PRIVATE);
        int serverPort = getConfiguredServerPort(prefs);

        if (isRunning) {
            mServerStatusCard.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_running_container));
            mServerStatusCard.setStrokeColor(ContextCompat.getColor(this, R.color.status_running_stroke));
            mStatusIconBadge.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_running_icon_bg));
            mStatusIcon.setImageResource(R.drawable.ic_status_running);
            ImageViewCompat.setImageTintList(mStatusIcon,
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_running)));

            int onContainer = ContextCompat.getColor(this, R.color.status_running_on_container);
            mStatusTitle.setText(R.string.server_running_status);
            mStatusTitle.setTextColor(onContainer);
            mStatusSubtitle.setText(getString(R.string.running_instrument, serverPort));
            mStatusSubtitle.setTextColor(onContainer);
            mStopServerBtn.setVisibility(View.VISIBLE);

            mAdbConnectBtn.setEnabled(false);
            mRootConnectBtn.setEnabled(false);
            mAdbConnectBtn.setAlpha(0.45f);
            mRootConnectBtn.setAlpha(0.45f);
        } else {
            mServerStatusCard.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_stopped_container));
            mServerStatusCard.setStrokeColor(ContextCompat.getColor(this, R.color.status_stopped_stroke));
            mStatusIconBadge.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_stopped_icon_bg));
            mStatusIcon.setImageResource(R.drawable.ic_status_stopped);
            ImageViewCompat.setImageTintList(mStatusIcon,
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_stopped)));

            int onContainer = ContextCompat.getColor(this, R.color.status_stopped_on_container);
            mStatusTitle.setText(R.string.server_stopped_status);
            mStatusTitle.setTextColor(onContainer);
            mStatusSubtitle.setText(R.string.stopped_instrument);
            mStatusSubtitle.setTextColor(onContainer);
            mStopServerBtn.setVisibility(View.GONE);

            mAdbConnectBtn.setEnabled(true);
            mRootConnectBtn.setEnabled(true);
            mAdbConnectBtn.setAlpha(1.0f);
            mRootConnectBtn.setAlpha(1.0f);
        }
    }

    public void onSettingBtn_click(View view) {
        Intent intent = new Intent(this, SettingsActivity.class);
        startActivity(intent);
    }

    private void handleStartResultIntent(@Nullable Intent intent) {
        ServerStartTracker tracker = ServerStartTracker.getInstance();
        boolean showStartResult = intent != null && intent.getBooleanExtra(EXTRA_SHOW_START_RESULT, false);
        long requestedSessionId = intent != null ? intent.getLongExtra(EXTRA_START_SESSION_ID, 0L) : 0L;

        ServerStartTracker.Snapshot existing = tracker.getCurrentSnapshot();
        if (showStartResult && existing != null && requestedSessionId > 0L && existing.sessionId == requestedSessionId) {
            renderProgressDialog(existing);
            return;
        }

        if (showStartResult || existing == null) {
            ServerStartTracker.Snapshot handoff = tracker.consumePendingHandoff(this, HANDOFF_MAX_AGE_MS);
            if (handoff != null) {
                renderProgressDialog(handoff);
                verifyHandoffServer(handoff.sessionId, handoff.serverPort);
            }
        }
    }

    private void verifyHandoffServer(long sessionId, int serverPort) {
        mExecutor.execute(() -> {
            ServerStartTracker tracker = ServerStartTracker.getInstance();
            long deadline = SystemClock.elapsedRealtime() + HANDOFF_VERIFY_TIMEOUT_MS;
            while (SystemClock.elapsedRealtime() < deadline) {
                if (tracker.isCancelled(sessionId) || Thread.currentThread().isInterrupted()) {
                    return;
                }
                if (Common.pingServer("127.0.0.1", serverPort, 500)) {
                    tracker.markSuccess(sessionId, "Server is running on 127.0.0.1:" + serverPort);
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed()) {
                            updateServiceStatusCard(true);
                        }
                    });
                    return;
                }
                SystemClock.sleep(400);
            }

            tracker.markFailure(
                    sessionId,
                    "Server did not respond on 127.0.0.1:" + serverPort + ".",
                    "Check logcat for ServerInstrumentation or Py2niumService errors."
            );
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    updateServiceStatusCard(Common.isRunningUnderTest());
                }
            });
        });
    }

    private void showAdbConnectionDialog() {
        View dialogView = getLayoutInflater().inflate(R.layout.adb_connect_view, null);
        ScrollView dialogScroll = dialogView.findViewById(R.id.adbDialogScroll);
        MaterialButton connectBtn = dialogView.findViewById(R.id.connectButton);
        MaterialButton cancelBtn = dialogView.findViewById(R.id.cancelButton);
        TextInputLayout connectPortLayout = dialogView.findViewById(R.id.adbPortTextBox);
        MaterialCheckBox pairFirstCheckBox = dialogView.findViewById(R.id.pairFirstCheckBox);
        LinearLayout pairingSection = dialogView.findViewById(R.id.pairingSection);
        TextInputLayout pairingPortLayout = dialogView.findViewById(R.id.pairingPortTextBox);
        TextInputLayout pairCodeLayout = dialogView.findViewById(R.id.pairingCodeTextBox);

        SharedPreferences prefs = getSharedPreferences(SettingsActivity.SETTINGS_NAME, MODE_PRIVATE);
        boolean supportsWirelessPairing = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R;

        if (supportsWirelessPairing) {
            pairFirstCheckBox.setVisibility(View.VISIBLE);
            connectPortLayout.setHelperText(getString(R.string.adb_connect_port_helper));
            pairFirstCheckBox.setOnCheckedChangeListener((buttonView, isChecked) -> {
                pairingSection.setVisibility(isChecked ? View.VISIBLE : View.GONE);
                if (isChecked) {
                    dialogScroll.post(() -> dialogScroll.fullScroll(View.FOCUS_DOWN));
                } else {
                    pairingPortLayout.setError(null);
                    pairCodeLayout.setError(null);
                }
            });
        } else {
            pairFirstCheckBox.setVisibility(View.GONE);
            pairingSection.setVisibility(View.GONE);
            connectPortLayout.setHelperText(getString(R.string.adb_connect_port_helper_legacy));
            if (connectPortLayout.getEditText() != null) {
                connectPortLayout.getEditText().setText(String.valueOf(prefs.getInt("adbPort", DEFAULT_ADB_PORT)));
            }
        }

        if (pairCodeLayout.getEditText() != null) {
            pairCodeLayout.getEditText().setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    connectBtn.performClick();
                    return true;
                }
                return false;
            });
        }

        AlertDialog dialog = new MaterialAlertDialogBuilder(this, R.style.MaterialAlertDialog_Rounded)
                .setView(dialogView)
                .create();
        dialog.setCanceledOnTouchOutside(false);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        connectBtn.setOnClickListener(v -> {
            String connectPortStr = getInputText(connectPortLayout);
            boolean pairFirst = supportsWirelessPairing && pairFirstCheckBox.isChecked();
            String pairingPortStr = getInputText(pairingPortLayout);
            String pairCode = getInputText(pairCodeLayout);

            int connectPort = 0;
            if (!connectPortStr.isEmpty()) {
                Integer parsed = parsePortOrNull(connectPortStr);
                if (parsed == null) {
                    connectPortLayout.setError("Port must be between 1 and 65535");
                    return;
                }
                connectPort = parsed;
            } else if (!supportsWirelessPairing) {
                connectPortLayout.setError("Port is required");
                return;
            }
            connectPortLayout.setError(null);

            int pairingPort = 0;
            if (pairFirst) {
                if (pairingPortStr.isEmpty()) {
                    pairingPortLayout.setError("Pairing port is required");
                    return;
                }
                Integer parsedPairPort = parsePortOrNull(pairingPortStr);
                if (parsedPairPort == null) {
                    pairingPortLayout.setError("Port must be between 1 and 65535");
                    return;
                }
                pairingPort = parsedPairPort;
                if (connectPort > 0 && connectPort == pairingPort) {
                    pairingPortLayout.setError("Connect port and pairing port must be different");
                    return;
                }
                pairingPortLayout.setError(null);

                if (pairCode.isEmpty()) {
                    pairCodeLayout.setError("Pairing code is required");
                    return;
                }
                pairCodeLayout.setError(null);
            }

            int serverPort = getConfiguredServerPort(prefs);
            ServerStartTracker tracker = ServerStartTracker.getInstance();
            long sessionId = tracker.startSession("ADB", serverPort);

            dialog.dismiss();
            ServerStartTracker.Snapshot snapshot = tracker.getCurrentSnapshot();
            if (snapshot != null) {
                renderProgressDialog(snapshot);
            }

            Bundle bundle = new Bundle();
            bundle.putInt(TestRunnerService.EXTRA_METHOD, TestRunnerService.ADB_METHOD);
            bundle.putInt(TestRunnerService.EXTRA_SERVER_PORT, serverPort);
            bundle.putBoolean(TestRunnerService.EXTRA_FROM_UI, true);
            bundle.putLong(TestRunnerService.EXTRA_SESSION_ID, sessionId);
            if (connectPort > 0) {
                bundle.putInt(TestRunnerService.EXTRA_ADB_PORT, connectPort);
            }
            if (pairFirst) {
                bundle.putInt(TestRunnerService.EXTRA_PAIR_PORT, pairingPort);
                bundle.putString(TestRunnerService.EXTRA_PAIR_CODE, pairCode);
            }

            startServer(bundle);
        });

        cancelBtn.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    private void startByRoot() {
        SharedPreferences prefs = getSharedPreferences(SettingsActivity.SETTINGS_NAME, MODE_PRIVATE);
        int serverPort = getConfiguredServerPort(prefs);
        String configuredSu = prefs.getString("suBinaryPath", null);

        ServerStartTracker tracker = ServerStartTracker.getInstance();
        long sessionId = tracker.startSession("Root", serverPort);
        ServerStartTracker.Snapshot snapshot = tracker.getCurrentSnapshot();
        if (snapshot != null) {
            renderProgressDialog(snapshot);
        }

        tracker.updateStep(sessionId, "Checking root binary...", "Searching for su binary...");

        mExecutor.execute(() -> {
            String binary = configuredSu != null ? configuredSu.trim() : "";
            if (binary.isEmpty()) {
                binary = Common.findSuBinary();
            }

            if (tracker.isCancelled(sessionId)) {
                return;
            }

            if (binary == null || binary.isEmpty() || !Common.isBinaryExist(binary)) {
                tracker.markFailure(
                        sessionId,
                        "Root binary (su) not found.",
                        "Ensure your device is rooted or set a valid su binary path in Settings."
                );
                return;
            }

            final String finalBinary = binary;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || tracker.isCancelled(sessionId)) {
                    return;
                }
                Bundle bundle = new Bundle();
                bundle.putInt(TestRunnerService.EXTRA_METHOD, TestRunnerService.ROOT_METHOD);
                bundle.putInt(TestRunnerService.EXTRA_SERVER_PORT, serverPort);
                bundle.putBoolean(TestRunnerService.EXTRA_FROM_UI, true);
                bundle.putLong(TestRunnerService.EXTRA_SESSION_ID, sessionId);
                bundle.putString(TestRunnerService.EXTRA_SU_BINARY_PATH, finalBinary);
                startServer(bundle);
            });
        });
    }

    private void startServer(@NonNull Bundle bundle) {
        Intent intent = new Intent(this, TestRunnerService.class);
        intent.putExtras(bundle);
        startService(intent);
    }

    private void ensureProgressDialog() {
        if (mProgressDialog != null) {
            return;
        }
        View view = getLayoutInflater().inflate(R.layout.server_start_progress_dialog, null);
        mDialogProgress = view.findViewById(R.id.startDialogProgress);
        mDialogStatusBadge = view.findViewById(R.id.startDialogStatusBadge);
        mDialogStatusIcon = view.findViewById(R.id.startDialogStatusIcon);
        mDialogTitle = view.findViewById(R.id.startDialogTitle);
        mDialogSubtitle = view.findViewById(R.id.startDialogSubtitle);
        mDialogResultBanner = view.findViewById(R.id.startDialogResultBanner);
        mDialogResultText = view.findViewById(R.id.startDialogResultText);
        mDialogLogScroll = view.findViewById(R.id.startDialogLogScroll);
        mDialogLogText = view.findViewById(R.id.startDialogLogText);
        mDialogCopyBtn = view.findViewById(R.id.startDialogCopyBtn);
        mDialogActionBtn = view.findViewById(R.id.startDialogActionBtn);

        mProgressDialog = new MaterialAlertDialogBuilder(this, R.style.MaterialAlertDialog_Rounded)
                .setView(view)
                .create();
        mProgressDialog.setCanceledOnTouchOutside(false);
        mProgressDialog.setOnCancelListener(d -> ServerStartTracker.getInstance().clearSession());
    }

    private void renderProgressDialog(@NonNull ServerStartTracker.Snapshot snapshot) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        ensureProgressDialog();
        AlertDialog dialog = mProgressDialog;
        if (dialog == null) {
            return;
        }
        if (!dialog.isShowing()) {
            dialog.show();
        }

        mDialogLogText.setText(snapshot.logText);
        mDialogLogScroll.post(() -> mDialogLogScroll.fullScroll(View.FOCUS_DOWN));

        mDialogCopyBtn.setOnClickListener(v -> {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("Py2nium Start Log", snapshot.logText));
                Toast.makeText(this, R.string.log_copied_toast, Toast.LENGTH_SHORT).show();
            }
        });

        switch (snapshot.status) {
            case RUNNING:
                mDialogProgress.setVisibility(View.VISIBLE);
                mDialogStatusBadge.setVisibility(View.GONE);
                mDialogTitle.setText(getString(R.string.start_dialog_title_running) + " (" + snapshot.methodLabel + ")");
                mDialogTitle.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
                mDialogSubtitle.setText(snapshot.currentStep);
                mDialogResultBanner.setVisibility(View.GONE);

                mProgressDialog.setCancelable(false);
                mProgressDialog.setCanceledOnTouchOutside(false);
                mDialogActionBtn.setText(R.string.cancel_text);
                mDialogActionBtn.setOnClickListener(v -> {
                    ServerStartTracker.getInstance().cancelSession(snapshot.sessionId);
                    Intent cancelIntent = new Intent(this, TestRunnerService.class);
                    cancelIntent.setAction(TestRunnerService.ACTION_CANCEL_START);
                    startService(cancelIntent);
                });
                break;

            case SUCCESS:
                mDialogProgress.setVisibility(View.GONE);
                mDialogStatusBadge.setVisibility(View.VISIBLE);
                mDialogStatusBadge.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_running_icon_bg));
                mDialogStatusIcon.setImageResource(R.drawable.ic_status_running);
                ImageViewCompat.setImageTintList(mDialogStatusIcon,
                        ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_running)));
                mDialogTitle.setText(R.string.start_dialog_title_success);
                mDialogTitle.setTextColor(ContextCompat.getColor(this, R.color.status_running));
                mDialogSubtitle.setText("Listening on 127.0.0.1:" + snapshot.serverPort);

                mDialogResultBanner.setVisibility(View.VISIBLE);
                mDialogResultBanner.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_running_container));
                mDialogResultBanner.setStrokeColor(ContextCompat.getColor(this, R.color.status_running_stroke));
                mDialogResultText.setTextColor(ContextCompat.getColor(this, R.color.status_running_on_container));
                mDialogResultText.setText(snapshot.resultSummary);

                mProgressDialog.setCancelable(true);
                mProgressDialog.setCanceledOnTouchOutside(false);
                mDialogActionBtn.setText(R.string.close_text);
                mDialogActionBtn.setOnClickListener(v -> {
                    if (mProgressDialog != null) {
                        mProgressDialog.dismiss();
                    }
                    ServerStartTracker.getInstance().clearSession();
                });

                updateServiceStatusCard(true);
                break;

            case FAILED:
                mDialogProgress.setVisibility(View.GONE);
                mDialogStatusBadge.setVisibility(View.VISIBLE);
                mDialogStatusBadge.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_stopped_icon_bg));
                mDialogStatusIcon.setImageResource(R.drawable.ic_error_outline);
                ImageViewCompat.setImageTintList(mDialogStatusIcon,
                        ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_stopped)));
                mDialogTitle.setText(R.string.start_dialog_title_failed);
                mDialogTitle.setTextColor(ContextCompat.getColor(this, R.color.status_stopped));
                mDialogSubtitle.setText(snapshot.currentStep);

                StringBuilder banner = new StringBuilder(snapshot.resultSummary);
                if (snapshot.resultHint != null && !snapshot.resultHint.trim().isEmpty()) {
                    banner.append("\n\nHint: ").append(snapshot.resultHint.trim());
                }
                mDialogResultBanner.setVisibility(View.VISIBLE);
                mDialogResultBanner.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_stopped_container));
                mDialogResultBanner.setStrokeColor(ContextCompat.getColor(this, R.color.status_stopped_stroke));
                mDialogResultText.setTextColor(ContextCompat.getColor(this, R.color.status_stopped_on_container));
                mDialogResultText.setText(banner.toString());

                mProgressDialog.setCancelable(true);
                mProgressDialog.setCanceledOnTouchOutside(false);
                mDialogActionBtn.setText(R.string.close_text);
                mDialogActionBtn.setOnClickListener(v -> {
                    if (mProgressDialog != null) {
                        mProgressDialog.dismiss();
                    }
                    ServerStartTracker.getInstance().clearSession();
                });
                break;
        }
    }

    private static int getConfiguredServerPort(@NonNull SharedPreferences prefs) {
        int port = prefs.getInt("serverPort", DEFAULT_SERVER_PORT);
        return (port >= 1 && port <= 65535) ? port : DEFAULT_SERVER_PORT;
    }

    @NonNull
    private static String getInputText(@NonNull TextInputLayout layout) {
        return layout.getEditText() != null ? layout.getEditText().getText().toString().trim() : "";
    }

    @Nullable
    private static Integer parsePortOrNull(@NonNull String raw) {
        try {
            int port = Integer.parseInt(raw.trim());
            return (port >= 1 && port <= 65535) ? port : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void checkPy2niumServerExist() {
        PackageManager pm = getPackageManager();
        try {
            pm.getApplicationInfo("io.py2nium.server.test", 0);
        } catch (PackageManager.NameNotFoundException e) {
            new MaterialAlertDialogBuilder(this, R.style.MaterialAlertDialog_Rounded)
                    .setTitle("Error")
                    .setMessage("Py2nium server test apk not found")
                    .setPositiveButton("OK", (dialog, which) -> {
                        dialog.dismiss();
                        finish();
                    })
                    .show();
        }
    }
}
