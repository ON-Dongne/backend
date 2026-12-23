package com.ondongne.push.infra;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 웹 푸시 내용 암호화 (RFC 8291, aes128gcm). 전달 서비스는 내용을 읽을 수 없고, 길이를 모두 같게 맞춰 경보인지 해제인지도
 * 알 수 없다 (007 research.md 2장).
 */
public final class WebPushCrypto {

	/** 암호화하기 전에 맞추는 길이. */
	static final int PADDED_LENGTH = 2048;

	private static final int PUBLIC_KEY_LENGTH = 65;

	private static final int SECRET_LENGTH = 32;

	private static final int SALT_LENGTH = 16;

	private static final int RECORD_SIZE = 4096;

	private static final SecureRandom RANDOM = new SecureRandom();

	private static final ECParameterSpec P256 = p256();

	private WebPushCrypto() {
	}

	/**
	 * 보낼 때마다 새 키 쌍과 새 salt를 쓴다.
	 * @param userPublicKey 휴대폰의 공개 키({@code p256dh}, base64url)
	 * @param userAuth 휴대폰의 {@code auth}(base64url)
	 */
	public static byte[] encrypt(byte[] plain, String userPublicKey, String userAuth) throws GeneralSecurityException {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
		generator.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
		KeyPair pair = generator.generateKeyPair();
		byte[] salt = new byte[SALT_LENGTH];
		RANDOM.nextBytes(salt);
		return encrypt(plain, PADDED_LENGTH, decode(userPublicKey), decode(userAuth), (ECPrivateKey) pair.getPrivate(),
				raw((ECPublicKey) pair.getPublic()), salt);
	}

	static byte[] encrypt(byte[] plain, int paddedLength, byte[] userPublicKey, byte[] userAuth, ECPrivateKey privateKey,
			byte[] publicKey, byte[] salt) throws GeneralSecurityException {
		if (paddedLength > 0 && plain.length >= paddedLength) {
			throw new IllegalArgumentException("push message too long");
		}
		KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
		agreement.init(privateKey);
		agreement.doPhase(publicKey(userPublicKey), true);
		byte[] sharedKey = hmac(userAuth, agreement.generateSecret());
		byte[] keyMaterial = hmac(sharedKey, ascii("WebPush: info\0"), userPublicKey, publicKey, new byte[] { 1 });
		byte[] secret = hmac(salt, keyMaterial);
		byte[] contentKey = Arrays.copyOf(hmac(secret, ascii("Content-Encoding: aes128gcm\0"), new byte[] { 1 }), 16);
		byte[] nonce = Arrays.copyOf(hmac(secret, ascii("Content-Encoding: nonce\0"), new byte[] { 1 }), 12);

		byte[] padded = Arrays.copyOf(plain, Math.max(plain.length + 1, paddedLength));
		padded[plain.length] = 2; // 마지막 레코드라는 표시
		Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
		cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(contentKey, "AES"), new GCMParameterSpec(128, nonce));
		byte[] encrypted = cipher.doFinal(padded);
		return ByteBuffer.allocate(SALT_LENGTH + 4 + 1 + PUBLIC_KEY_LENGTH + encrypted.length)
			.put(salt)
			.putInt(RECORD_SIZE)
			.put((byte) PUBLIC_KEY_LENGTH)
			.put(publicKey)
			.put(encrypted)
			.array();
	}

	/** 압축하지 않은 65바이트 공개 키를 읽는다. 곡선 위의 점이 아니면 거절한다. */
	public static ECPublicKey publicKey(byte[] raw) throws GeneralSecurityException {
		if (raw.length != PUBLIC_KEY_LENGTH || raw[0] != 4) {
			throw new GeneralSecurityException("bad public key");
		}
		BigInteger x = new BigInteger(1, Arrays.copyOfRange(raw, 1, 33));
		BigInteger y = new BigInteger(1, Arrays.copyOfRange(raw, 33, 65));
		BigInteger prime = ((ECFieldFp) P256.getCurve().getField()).getP();
		BigInteger right = x.pow(3).add(P256.getCurve().getA().multiply(x)).add(P256.getCurve().getB()).mod(prime);
		if (x.compareTo(prime) >= 0 || y.compareTo(prime) >= 0 || !y.multiply(y).mod(prime).equals(right)) {
			throw new GeneralSecurityException("public key not on curve");
		}
		return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), P256));
	}

	public static ECPrivateKey privateKey(byte[] raw) throws GeneralSecurityException {
		BigInteger secret = new BigInteger(1, raw);
		if (raw.length != SECRET_LENGTH || secret.signum() == 0 || secret.compareTo(P256.getOrder()) >= 0) {
			throw new GeneralSecurityException("bad private key");
		}
		return (ECPrivateKey) KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(secret, P256));
	}

	/** 공개 키를 압축하지 않은 65바이트로 바꾼다. */
	public static byte[] raw(ECPublicKey key) {
		byte[] out = new byte[PUBLIC_KEY_LENGTH];
		out[0] = 4;
		copy(key.getW().getAffineX(), out, 1);
		copy(key.getW().getAffineY(), out, 33);
		return out;
	}

	public static byte[] decode(String base64Url) {
		return Base64.getUrlDecoder().decode(base64Url);
	}

	public static String encode(byte[] value) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
	}

	private static void copy(BigInteger value, byte[] out, int at) {
		byte[] bytes = value.toByteArray();
		int length = Math.min(SECRET_LENGTH, bytes.length);
		System.arraycopy(bytes, bytes.length - length, out, at + SECRET_LENGTH - length, length);
	}

	private static byte[] hmac(byte[] key, byte[]... parts) throws GeneralSecurityException {
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(key, "HmacSHA256"));
		for (byte[] part : parts) {
			mac.update(part);
		}
		return mac.doFinal();
	}

	private static byte[] ascii(String value) {
		return value.getBytes(StandardCharsets.US_ASCII);
	}

	private static ECParameterSpec p256() {
		try {
			AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
			parameters.init(new ECGenParameterSpec("secp256r1"));
			return parameters.getParameterSpec(ECParameterSpec.class);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("P-256 not supported", ex);
		}
	}

}
