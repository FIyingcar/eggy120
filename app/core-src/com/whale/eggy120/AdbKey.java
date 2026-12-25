package com.whale.eggy120;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAKeyGenParameterSpec;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLContext;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509ExtendedTrustManager;

/**
 * ADB 身份：RSA-2048 密钥对（私有目录持久化）+ 自签 X.509 证书（TLS 客户端证书 + ADB 公钥格式）。
 * 证书/公钥编码参考 Shizuku (Apache-2.0)。
 */
final class AdbKey {

    /** SHA-1 DigestInfo 前缀（ADB AUTH 签名 = PKCS#1 v1.5 填充 + DigestInfo + 原始 token） */
    private static final byte[] DIGEST_INFO_SHA1 = {
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
    };

    private final RSAPrivateKey privateKey;
    private final RSAPublicKey publicKey;
    private final X509Certificate certificate;
    private final byte[] adbPublicKey;

    private AdbKey(RSAPrivateKey priv, RSAPublicKey pub, X509Certificate cert) {
        this.privateKey = priv;
        this.publicKey = pub;
        this.certificate = cert;
        this.adbPublicKey = encodeAdbPublicKey(pub, "eggy120@local");
    }

    static AdbKey get(Context ctx) {
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences("ak", Context.MODE_PRIVATE);
        try {
            RSAPrivateKey priv = null;
            String b64 = sp.getString("k2", null);
            if (b64 != null) {
                try {
                    byte[] der = Base64.decode(b64, Base64.NO_WRAP);
                    priv = (RSAPrivateKey) KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
                } catch (Throwable ignored) {
                }
            }
            if (priv == null) {
                KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
                kpg.initialize(new RSAKeyGenParameterSpec(2048, RSAKeyGenParameterSpec.F4));
                java.security.KeyPair kp = kpg.generateKeyPair();
                priv = (RSAPrivateKey) kp.getPrivate();
                sp.edit().putString("k2", Base64.encodeToString(priv.getEncoded(), Base64.NO_WRAP)).commit();
            }
            RSAPublicKey pub = (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(
                    new java.security.spec.RSAPublicKeySpec(priv.getModulus(), RSAKeyGenParameterSpec.F4));
            X509Certificate cert = selfSignedCert(priv, pub);
            return new AdbKey(priv, pub, cert);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    byte[] getAdbPublicKey() {
        return adbPublicKey;
    }

    /** ADB shell 令牌签名（PKCS#1 v1.5，与 AOSP/Shizuku 相同） */
    byte[] sign(byte[] token) {
        try {
            int block = 256;
            byte[] prefix = new byte[block - token.length];
            prefix[0] = 0x00;
            prefix[1] = 0x01;
            int padEnd = block - token.length - 1 - DIGEST_INFO_SHA1.length;
            for (int i = 2; i < padEnd; i++) prefix[i] = (byte) 0xFF;
            prefix[padEnd] = 0x00;
            System.arraycopy(DIGEST_INFO_SHA1, 0, prefix, padEnd + 1, DIGEST_INFO_SHA1.length);
            Cipher c = Cipher.getInstance("RSA/ECB/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, privateKey);
            c.update(prefix);
            return c.doFinal(token);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    SSLContext sslContext() {
        try {
            SSLContext sc = SSLContext.getInstance("TLSv1.3");
            sc.init(new javax.net.ssl.KeyManager[]{new KeyManagerImpl()},
                    new javax.net.ssl.TrustManager[]{new TrustManagerImpl()}, new SecureRandom());
            return sc;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private final class KeyManagerImpl extends X509ExtendedKeyManager {
        private final String alias = "k";

        @Override
        public String[] getClientAliases(String keyType, Principal[] issuers) {
            return keyType != null && keyType.contains("RSA") ? new String[]{alias} : null;
        }

        @Override
        public String chooseClientAlias(String[] keyTypes, Principal[] issuers, java.net.Socket socket) {
            if (keyTypes != null) {
                for (String kt : keyTypes) if ("RSA".equals(kt) || kt.contains("RSA")) return alias;
            }
            return null;
        }

        @Override
        public String[] getServerAliases(String keyType, Principal[] issuers) {
            return null;
        }

        @Override
        public String chooseServerAlias(String keyType, Principal[] issuers, java.net.Socket socket) {
            return null;
        }

        @Override
        public X509Certificate[] getCertificateChain(String a) {
            return alias.equals(a) ? new X509Certificate[]{certificate} : null;
        }

        @Override
        public PrivateKey getPrivateKey(String a) {
            return alias.equals(a) ? privateKey : null;
        }
    }

    private static final class TrustManagerImpl extends X509ExtendedTrustManager {
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, java.net.Socket socket) {}
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {}
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {}
        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, java.net.Socket socket) {}
        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {}
        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {}
        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }

    // ---------------------------------------------------------------- 自签 X.509（纯 DER，无第三方库）

    private static X509Certificate selfSignedCert(RSAPrivateKey priv, RSAPublicKey pub) throws Exception {
        byte[] name = derSeq(derSet(derSeq(derOid(new byte[]{0x55, 0x04, 0x03}), derPrintable("00"))));
        byte[] alg = derSeq(derOid(new byte[]{0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d, 0x01, 0x01, 0x0b}), derNull());
        byte[] validity = derSeq(derUtc("700101000000Z"), derUtc("480101000000Z"));
        byte[] tbs = derSeq(
                derExplicit0(derInt(BigInteger.valueOf(2))),
                derInt(BigInteger.ONE),
                alg,
                name,
                validity,
                name,
                pub.getEncoded()
        );
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(priv);
        sig.update(tbs);
        byte[] s = sig.sign();
        byte[] bitStr = new byte[1 + s.length];
        bitStr[0] = 0;
        System.arraycopy(s, 0, bitStr, 1, s.length);
        byte[] certDer = derSeq(tbs, alg, derTlv((byte) 0x03, bitStr));
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        return (X509Certificate) cf.generateCertificate(new ByteArrayInputStream(certDer));
    }

    private static byte[] derInt(BigInteger v) {
        byte[] b = v.toByteArray();
        return derTlv((byte) 0x02, b);
    }

    private static byte[] derNull() {
        return new byte[]{0x05, 0x00};
    }

    private static byte[] derOid(byte[] body) {
        return derTlv((byte) 0x06, body);
    }

    private static byte[] derUtc(String s) {
        return derTlv((byte) 0x17, s.getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] derPrintable(String s) {
        return derTlv((byte) 0x13, s.getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] derExplicit0(byte[] inner) {
        return derTlv((byte) 0xA0, inner);
    }

    private static byte[] derSeq(byte[]... parts) {
        byte[] body = concat(parts);
        return derTlv((byte) 0x30, body);
    }

    private static byte[] derSet(byte[]... parts) {
        byte[] body = concat(parts);
        return derTlv((byte) 0x31, body);
    }

    private static byte[] concat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) n += p.length;
        byte[] out = new byte[n];
        int off = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, off, p.length);
            off += p.length;
        }
        return out;
    }

    private static byte[] derTlv(byte tag, byte[] body) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bos.write(tag);
        int len = body.length;
        if (len < 0x80) {
            bos.write(len);
        } else if (len < 0x100) {
            bos.write(0x81);
            bos.write(len);
        } else if (len < 0x10000) {
            bos.write(0x82);
            bos.write(len >> 8);
            bos.write(len);
        } else {
            bos.write(0x83);
            bos.write(len >> 16);
            bos.write(len >> 8);
            bos.write(len);
        }
        bos.write(body, 0, body.length);
        return bos.toByteArray();
    }

    // ---------------------------------------------------------------- ADB 公钥编码

    private static byte[] encodeAdbPublicKey(RSAPublicKey pub, String name) {
        try {
            final int MOD_BYTES = 256;
            final int WORDS = MOD_BYTES / 4;
            BigInteger n = pub.getModulus();
            BigInteger r32 = BigInteger.ONE.shiftLeft(32);
            BigInteger n0inv = n.mod(r32).modInverse(r32).negate();
            BigInteger r = BigInteger.ONE.shiftLeft(MOD_BYTES * 8);
            BigInteger rr = r.modPow(BigInteger.valueOf(2), n);

            ByteBuffer buf = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN);
            buf.putInt(WORDS);
            buf.putInt(n0inv.intValue());
            putWords(buf, n, WORDS);
            putWords(buf, rr, WORDS);
            buf.putInt(pub.getPublicExponent().intValue());

            byte[] b64 = Base64.encodeToString(buf.array(), Base64.NO_WRAP).getBytes(StandardCharsets.US_ASCII);
            byte[] suffix = (" " + name + "\u0000").getBytes(StandardCharsets.UTF_8);
            return concat(b64, suffix);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void putWords(ByteBuffer buf, BigInteger v, int words) {
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger tmp = v;
        for (int i = 0; i < words; i++) {
            BigInteger[] qr = tmp.divideAndRemainder(r32);
            tmp = qr[0];
            buf.putInt(qr[1].intValue());
        }
    }
}
