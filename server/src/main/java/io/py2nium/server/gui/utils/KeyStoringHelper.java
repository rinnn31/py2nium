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


package io.py2nium.server.gui.utils;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.bouncycastle.asn1.ASN1Sequence;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo;
import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.OperatorCreationException;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Date;

public class KeyStoringHelper {
    private static final String TAG = "KeyStoringHelper";
    private static final String PRIVATE_KEY_FILE = "py2nium_adb_key.pk8";
    private static final String CERTIFICATE_FILE = "py2nium_adb_cert.der";
    private static final long CERT_VALIDITY_MS = 10L * 365L * 86_400_000L;

    @Nullable
    public static PrivateKey getPrivateKey(@NonNull Context context) {
        File keyFile = new File(context.getFilesDir(), PRIVATE_KEY_FILE);
        if (!keyFile.isFile()) {
            return null;
        }
        try {
            byte[] encoded = readFileBytes(keyFile);
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(encoded));
        } catch (Exception e) {
            Log.w(TAG, "Failed to load stored ADB private key", e);
            return null;
        }
    }

    @Nullable
    public static Certificate getCertificate(@NonNull Context context) {
        File certFile = new File(context.getFilesDir(), CERTIFICATE_FILE);
        if (!certFile.isFile()) {
            return null;
        }
        try {
            byte[] encoded = readFileBytes(certFile);
            return CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(encoded));
        } catch (Exception e) {
            Log.w(TAG, "Failed to load stored ADB certificate", e);
            return null;
        }
    }

    public static void generateAndStore(@NonNull Context context)
            throws GeneralSecurityException, IOException {
        File filesDir = context.getFilesDir();
        if (!filesDir.exists() && !filesDir.mkdirs()) {
            throw new IOException("Failed to create app files directory: " + filesDir);
        }

        KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("RSA");
        keyPairGenerator.initialize(2048, new SecureRandom());
        KeyPair keyPair = keyPairGenerator.generateKeyPair();

        long now = System.currentTimeMillis();
        X500Name subject = new X500Name("CN=Py2nium");
        BigInteger serial = BigInteger.valueOf(now);
        Date notBefore = new Date(now - 60_000L);
        Date notAfter = new Date(now + CERT_VALIDITY_MS);
        SubjectPublicKeyInfo publicKeyInfo = SubjectPublicKeyInfo.getInstance(
                ASN1Sequence.getInstance(keyPair.getPublic().getEncoded()));
        X509v3CertificateBuilder certificateBuilder = new X509v3CertificateBuilder(
                subject, serial, notBefore, notAfter, subject, publicKeyInfo);

        X509Certificate certificate;
        try {
            ContentSigner signer = new JcaContentSignerBuilder("SHA256withRSA")
                    .build(keyPair.getPrivate());
            X509CertificateHolder certificateHolder = certificateBuilder.build(signer);
            certificate = new JcaX509CertificateConverter()
                    .getCertificate(certificateHolder);
        } catch (OperatorCreationException e) {
            throw new GeneralSecurityException("Failed to sign ADB X.509 certificate", e);
        }

        byte[] privateKeyBytes = keyPair.getPrivate().getEncoded();
        if (privateKeyBytes == null || privateKeyBytes.length == 0) {
            throw new GeneralSecurityException("Generated private key is not exportable");
        }

        writeFileBytes(new File(filesDir, PRIVATE_KEY_FILE), privateKeyBytes);
        writeFileBytes(new File(filesDir, CERTIFICATE_FILE), certificate.getEncoded());
    }

    private static byte[] readFileBytes(@NonNull File file) throws IOException {
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = fis.read(buffer)) != -1) {
                bos.write(buffer, 0, read);
            }
            return bos.toByteArray();
        }
    }

    private static void writeFileBytes(@NonNull File file, @NonNull byte[] data) throws IOException {
        File tmpFile = new File(file.getParentFile(), file.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmpFile)) {
            fos.write(data);
            fos.flush();
        }
        if (file.exists() && !file.delete()) {
            Log.w(TAG, "Could not delete existing key file before rename: " + file.getName());
        }
        if (!tmpFile.renameTo(file)) {
            try (FileOutputStream fos = new FileOutputStream(file)) {
                fos.write(data);
                fos.flush();
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmpFile.delete();
            }
        }
    }
}
