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

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import io.py2nium.server.R;

public class SettingsActivity extends AppCompatActivity {
    public static final String SETTINGS_NAME = "Py2niumSettings";

    private TextInputLayout mServerPortLayout;
    private TextInputEditText mServerPortEditText;

    private TextInputLayout mAdbPortLayout;
    private TextInputEditText mAdbPortEditText;

    private TextInputEditText mSuBinaryPathEditText;
    private MaterialSwitch mStartOnBootSwitch;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        mServerPortLayout = findViewById(R.id.serverPortLayout);
        mServerPortEditText = findViewById(R.id.serverPort);
        mAdbPortLayout = findViewById(R.id.adbDefaultPortLayout);
        mAdbPortEditText = findViewById(R.id.adbDefaultPort);
        mSuBinaryPathEditText = findViewById(R.id.suPath);
        mStartOnBootSwitch = findViewById(R.id.startOnBootSwitch);

        findViewById(R.id.saveBtn).setOnClickListener(this::onSaveBtn_click);
        findViewById(R.id.backBtn).setOnClickListener(v -> finish());
        findViewById(R.id.startOnBootRow).setOnClickListener(v -> mStartOnBootSwitch.toggle());

        loadSettings();
    }

    private void onSaveBtn_click(View view) {
        String serverPortText = getTextTrimmed(mServerPortEditText);
        Integer serverPort = parseValidPort(serverPortText);
        if (serverPort == null) {
            mServerPortLayout.setError("Invalid port number. Must be between 1 and 65535");
            return;
        }
        mServerPortLayout.setError(null);

        String adbPortText = getTextTrimmed(mAdbPortEditText);
        Integer adbPort = parseValidPort(adbPortText);
        if (adbPort == null) {
            mAdbPortLayout.setError("Invalid port number. Must be between 1 and 65535");
            return;
        }
        mAdbPortLayout.setError(null);

        SharedPreferences sharedPreferences = getSharedPreferences(SETTINGS_NAME, MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit();
        editor.putInt("serverPort", serverPort);
        editor.putInt("adbPort", adbPort);
        editor.putString("suBinaryPath", getTextTrimmed(mSuBinaryPathEditText));
        editor.putBoolean("startOnBoot", mStartOnBootSwitch.isChecked());
        editor.apply();

        Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
    }

    private void loadSettings() {
        SharedPreferences sharedPreferences = getSharedPreferences(SETTINGS_NAME, MODE_PRIVATE);

        mServerPortEditText.setText(String.valueOf(sharedPreferences.getInt("serverPort", 8080)));
        mAdbPortEditText.setText(String.valueOf(sharedPreferences.getInt("adbPort", 5555)));
        mSuBinaryPathEditText.setText(sharedPreferences.getString("suBinaryPath", ""));
        mStartOnBootSwitch.setChecked(sharedPreferences.getBoolean("startOnBoot", false));
    }

    @NonNull
    private static String getTextTrimmed(@Nullable TextInputEditText editText) {
        if (editText == null || editText.getText() == null) {
            return "";
        }
        return editText.getText().toString().trim();
    }

    @Nullable
    private static Integer parseValidPort(@NonNull String raw) {
        if (raw.isEmpty()) {
            return null;
        }
        try {
            int port = Integer.parseInt(raw);
            return (port >= 1 && port <= 65535) ? port : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
