package com.ondongne.push.infra;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;

/**
 * 시험할 때마다 새로 만드는 키. 실제 키는 쓰지 않는다.
 */
public record PushTestKeys(String publicKey, String privateKey) {

	public static PushTestKeys create() {
		try {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
			generator.initialize(new ECGenParameterSpec("secp256r1"));
			KeyPair pair = generator.generateKeyPair();
			byte[] secret = new byte[32];
			byte[] value = ((ECPrivateKey) pair.getPrivate()).getS().toByteArray();
			int length = Math.min(32, value.length);
			System.arraycopy(value, value.length - length, secret, 32 - length, length);
			return new PushTestKeys(WebPushCrypto.encode(WebPushCrypto.raw((ECPublicKey) pair.getPublic())),
					WebPushCrypto.encode(secret));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** 곡선 위에 있지 않은 65바이트 값. */
	public static String offCurve() {
		byte[] raw = new byte[65];
		raw[0] = 4;
		raw[32] = 1;
		raw[64] = BigInteger.ONE.byteValue();
		return WebPushCrypto.encode(raw);
	}

}
