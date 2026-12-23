package com.ondongne.push.domain;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;

/**
 * 알림을 보낼 수 있는 주소인지 본다 (007 research.md 9장). 목록이 없으면 아무나 우리 서버가 내부망이나 다른 사이트로 요청하게
 * 만들 수 있다.
 */
public final class PushServiceHosts {

	private PushServiceHosts() {
	}

	/** {@code https}이고 포트가 443이며 목록에 있는 주소만 허용한다. */
	public static boolean allows(String endpoint, List<String> allowedHosts) {
		URI uri = parse(endpoint);
		if (uri == null || !"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null
				|| (uri.getPort() != -1 && uri.getPort() != 443)) {
			return false;
		}
		String host = hostOf(endpoint);
		return host != null && allowedHosts.stream().anyMatch((allowed) -> matches(host, allowed.toLowerCase(Locale.ROOT)));
	}

	/** 로그에 남길 호스트 이름. 주소로 읽을 수 없으면 {@code null}. */
	public static String hostOf(String endpoint) {
		URI uri = parse(endpoint);
		return (uri == null || uri.getHost() == null) ? null : uri.getHost().toLowerCase(Locale.ROOT);
	}

	private static boolean matches(String host, String allowed) {
		return allowed.startsWith("*.") ? host.endsWith(allowed.substring(1)) : host.equals(allowed);
	}

	private static URI parse(String endpoint) {
		try {
			return new URI(endpoint);
		}
		catch (URISyntaxException ex) {
			return null;
		}
	}

}
