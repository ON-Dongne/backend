import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;

/**
 * 알림 서명 키 한 쌍을 만들어 .env 끝에 넣는다. 값은 화면에 찍지 않는다 (007 contracts/push-delivery.md 5장).
 *
 * <pre>
 * java tools/push/VapidKeys.java            # 저장소 루트의 .env
 * docker run --rm -v "$PWD":/w -w /w eclipse-temurin:17 java tools/push/VapidKeys.java   # JDK가 없는 서버
 * </pre>
 *
 * 이미 키가 있으면 아무것도 바꾸지 않고 멈춘다. 키를 바꾸면 알림을 켠 휴대폰이 모두 다시 등록해야 하기 때문이다.
 */
public class VapidKeys {

	private static final String PUBLIC = "ONDONGNE_PUSH_PUBLIC_KEY";

	private static final String PRIVATE = "ONDONGNE_PUSH_PRIVATE_KEY";

	public static void main(String[] args) throws Exception {
		Path env = Path.of((args.length > 0) ? args[0] : ".env");
		if (!Files.isRegularFile(env)) {
			stop(".env 파일이 없습니다. 저장소 루트에서 실행하세요.");
		}
		String text = Files.readString(env, StandardCharsets.UTF_8);
		for (String line : text.split("\\R")) {
			String entry = line.strip();
			if ((entry.startsWith(PUBLIC + "=") || entry.startsWith(PRIVATE + "=")) && !entry.endsWith("=")) {
				stop("이미 서명 키가 있습니다. 바꾸지 않았습니다.");
			}
		}
		KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
		generator.initialize(new ECGenParameterSpec("secp256r1"));
		KeyPair pair = generator.generateKeyPair();
		ECPublicKey publicKey = (ECPublicKey) pair.getPublic();
		byte[] point = new byte[65];
		point[0] = 4;
		copy(publicKey.getW().getAffineX(), point, 1);
		copy(publicKey.getW().getAffineY(), point, 33);
		byte[] secret = new byte[32];
		copy(((ECPrivateKey) pair.getPrivate()).getS(), secret, 0);
		Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
		String lines = ((text.isEmpty() || text.endsWith("\n")) ? "" : "\n") + PUBLIC + "=" + encoder.encodeToString(point)
				+ "\n" + PRIVATE + "=" + encoder.encodeToString(secret) + "\n";
		Files.writeString(env, lines, StandardCharsets.UTF_8, StandardOpenOption.APPEND);
		System.out.println(".env에 서명 키 두 줄을 넣었습니다. 값은 화면에 보이지 않습니다.");
		System.out.println("ONDONGNE_PUSH_SUBJECT에 사이트 주소를 넣고 서버를 다시 켜세요.");
	}

	private static void copy(BigInteger value, byte[] out, int at) {
		byte[] bytes = value.toByteArray();
		int length = Math.min(32, bytes.length);
		System.arraycopy(bytes, bytes.length - length, out, at + 32 - length, length);
	}

	private static void stop(String message) {
		System.err.println(message);
		System.exit(1);
	}

}
