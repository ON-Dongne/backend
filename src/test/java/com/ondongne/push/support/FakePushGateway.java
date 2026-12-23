package com.ondongne.push.support;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.ondongne.push.domain.PushGateway;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 전달 서비스 대신 보낸 것을 적어 둔다. 휴대폰마다 답을 정할 수 있고, 정하지 않으면 받은 것으로 답한다.
 */
public class FakePushGateway implements PushGateway {

	private final List<Sent> sent = Collections.synchronizedList(new ArrayList<>());

	private final Map<String, Result> answers = Collections.synchronizedMap(new HashMap<>());

	private volatile Runnable whileSending = () -> {
	};

	@Override
	public Result send(Target target, Message message) {
		this.sent.add(new Sent(target.endpoint(), JsonMapper.shared().readTree(message.json()), message));
		this.whileSending.run();
		return this.answers.getOrDefault(target.endpoint(), Result.of(Outcome.ACCEPTED));
	}

	public void answer(String endpoint, Outcome outcome) {
		this.answers.put(endpoint, Result.of(outcome));
	}

	public void answer(String endpoint, Result result) {
		this.answers.put(endpoint, result);
	}

	public void whileSending(Runnable action) {
		this.whileSending = action;
	}

	/** 이 휴대폰으로 보낸 것. 다시 보낸 것도 모두 센다. */
	public List<Sent> to(String endpoint) {
		return List.copyOf(this.sent).stream().filter((one) -> one.endpoint().equals(endpoint)).toList();
	}

	public List<String> kinds(String endpoint) {
		return to(endpoint).stream().map((one) -> one.json().get("kind").asString()).toList();
	}

	public record Sent(String endpoint, JsonNode json, Message message) {
	}

}
