package com.cockpitlab.core.cap;

import java.io.File;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.Key;
import java.security.KeyFactory;
import java.security.KeyFactorySpi;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.Provider;
import java.security.PublicKey;
import java.security.Security;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.KeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;

/** 测试要看的、不对外开放的东西。 */
public final class Peek {
    /** 谷歌的 adb keygen 生成的一把公钥，私钥没有留。拿来核对我们自己写的格式和官方一字不差 */
    public static final String OFFICIAL = "QAAAAH/r43yBK2hjWW6tLTYvKdiVDm9SJO2wpwuhVZ7azRLikVOnx5eVjviYaojCLTWQ9XyBRd4Bsa8+3zQ0/3oRhmGJi9v+BZzXSvPE/VKONgi54D4fKQr6/EpWB7n1S93snKj4ZGN7likVSSvLImaWi3Waa/wsl4Px682J7+yKZIlsRz4eWg/v22e0FGubZLvP1PYVtPZkpue5wosMnh/3SIPHWXPg0ruJoUXad5nzeyGxaGLbRYRWb+kZHXZZy3Ia/OWKZ5ZwoAjhw9oE8+UVwcEvbjg8BOjy8VFof95IFUzYyqHYGCw059iYC9J0hx7n8U6WiDR2KojZEwZB0lYiVgEP/MSw7g+eagZ0nvvECvSzdgE2LwSEmdyxnf/r33PlKaHcQOE19+z+xEJAyLVM6A/fdJuF9r8Oieu0VXX4HV5KzRKYB1tTfgYq6le4gOXyri9vy1fxqao9grggzlcXqgJXkj8s0GLADJMqTd5H8lW5m1kHbyew2ZqefH6azVM78tRt+D6sLT0kVJVbrrhujm4y0iirFCVSuGZpO395/cEuCnJ2ZURGnIH//ssJSVDwkYvFaynGdCCRhuQvAvI/HJtPZ/7IHHTZVXyhiyIA75mw9DOqkgXkNkYyr7DMmK6tnTq8JmxjcTCnahLbwJgbvCCN/SHKMBUCz8BrEqnUik5ib9CYowEAAQA=";

    private Peek() { }

    public static String ip(String s) { return Mask.ip(s); }

    public static KeyPair key(File f) throws Exception { return AdbKey.load(f); }

    /** 像在安卓上那样把存着的钥匙读回来：给出的私钥只有模数和私钥指数，取不到公钥指数 */
    public static KeyPair keyOnAndroid(File f) throws Exception {
        Security.insertProviderAt(new Provider("LikeAndroid", "1", "") { { put("KeyFactory.RSA", LikeAndroid.class.getName()); } }, 1);
        try { return AdbKey.load(f); } finally { Security.removeProvider("LikeAndroid"); }
    }

    public static final class LikeAndroid extends KeyFactorySpi {
        private final KeyFactory real;

        public LikeAndroid() throws GeneralSecurityException { real = KeyFactory.getInstance("RSA", "SunRsaSign"); }

        @Override protected PrivateKey engineGeneratePrivate(KeySpec s) throws InvalidKeySpecException {
            RSAPrivateCrtKey k = (RSAPrivateCrtKey) real.generatePrivate(s);
            return new RSAPrivateKey() {
                @Override public BigInteger getModulus() { return k.getModulus(); }
                @Override public BigInteger getPrivateExponent() { return k.getPrivateExponent(); }
                @Override public String getAlgorithm() { return "RSA"; }
                @Override public String getFormat() { return k.getFormat(); }
                @Override public byte[] getEncoded() { return k.getEncoded(); }
            };
        }
        @Override protected PublicKey engineGeneratePublic(KeySpec s) throws InvalidKeySpecException { return real.generatePublic(s); }
        @Override protected <T extends KeySpec> T engineGetKeySpec(Key k, Class<T> c) throws InvalidKeySpecException { return real.getKeySpec(k, c); }
        @Override protected Key engineTranslateKey(Key k) throws InvalidKeyException { return real.translateKey(k); }
    }

    /** 从官方公钥里取出模数，用我们的写法再写一遍 */
    public static String again() throws Exception {
        byte[] b = Base64.getDecoder().decode(OFFICIAL), n = new byte[256];
        for (int i = 0; i < 256; i++) n[i] = b[8 + 255 - i];
        return Adb.publicKey((RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(new BigInteger(1, n), BigInteger.valueOf(65537))));
    }
}
