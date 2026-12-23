package com.ondongne.push.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import com.ondongne.push.config.PushProperties;

import org.springframework.stereotype.Component;

/**
 * 같은 IP의 등록 횟수 제한 (007 research.md 9장). IP는 메모리에만 두고 저장하거나 로그에 남기지 않는다.
 */
@Component
public class RegisterLimiter {

	private final PushProperties properties;

	private final Clock clock;

	/** 처음 등록한 시각 순서다. 앞에서부터 지난 것을 버린다. */
	private final Map<String, Window> windows = new LinkedHashMap<>();

	public RegisterLimiter(PushProperties properties, Clock clock) {
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * 한 번을 센다.
	 * @return 한도를 넘었으면 다시 해도 되는 때까지 남은 시간, 아니면 빈 값
	 */
	public synchronized Optional<Duration> acquire(String ip) {
		evictExpired();
		Instant now = this.clock.instant();
		Window window = this.windows.computeIfAbsent(ip, (key) -> new Window(now));
		if (window.count >= this.properties.getRegisterLimit()) {
			return Optional.of(Duration.between(now, window.startedAt.plus(this.properties.getRegisterWindow())));
		}
		window.count++;
		return Optional.empty();
	}

	/** 시간이 지난 IP를 버린다. */
	public synchronized void evictExpired() {
		Instant limit = this.clock.instant().minus(this.properties.getRegisterWindow());
		Iterator<Window> iterator = this.windows.values().iterator();
		while (iterator.hasNext() && !iterator.next().startedAt.isAfter(limit)) {
			iterator.remove();
		}
	}

	private static final class Window {

		private final Instant startedAt;

		private int count;

		private Window(Instant startedAt) {
			this.startedAt = startedAt;
		}

	}

}
