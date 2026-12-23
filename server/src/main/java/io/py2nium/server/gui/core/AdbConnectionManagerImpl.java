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
import android.os.Build;

import androidx.annotation.NonNull;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.util.concurrent.TimeUnit;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.py2nium.server.gui.utils.KeyStoringHelper;

public class AdbConnectionManagerImpl extends AbsAdbConnectionManager {
    private static final long CONNECT_TIMEOUT_SECONDS = 15L;

    private final PrivateKey mPrivateKey;
    private final Certificate mCertificate;

    private static AdbConnectionManagerImpl INSTANCE;

    public static synchronized AdbConnectionManagerImpl getInstance(@NonNull Context context)
            throws GeneralSecurityException, IOException {
        if (INSTANCE == null) {
            INSTANCE = new AdbConnectionManagerImpl(context.getApplicationContext());
        }
        return INSTANCE;
    }

    private AdbConnectionManagerImpl(@NonNull Context appContext)
            throws GeneralSecurityException, IOException {
        setApi(Build.VERSION.SDK_INT);
        setTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        setThrowOnUnauthorised(false);

        PrivateKey privateKey = KeyStoringHelper.getPrivateKey(appContext);
        Certificate certificate = KeyStoringHelper.getCertificate(appContext);
        if (privateKey == null || certificate == null) {
            KeyStoringHelper.generateAndStore(appContext);
            privateKey = KeyStoringHelper.getPrivateKey(appContext);
            certificate = KeyStoringHelper.getCertificate(appContext);
        }
        if (privateKey == null || certificate == null) {
            throw new IOException("Failed to load generated ADB key pair.");
        }

        mPrivateKey = privateKey;
        mCertificate = certificate;
    }

    @NonNull
    @Override
    protected PrivateKey getPrivateKey() {
        return mPrivateKey;
    }

    @NonNull
    @Override
    protected Certificate getCertificate() {
        return mCertificate;
    }

    @NonNull
    @Override
    protected String getDeviceName() {
        return "Py2nium Device";
    }
}
