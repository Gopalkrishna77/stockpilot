package com.stockpilot.shared;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Counts events per key inside a sliding window, in memory. That is enough for one server
 * instance; several instances would need a shared store.
 */
public final class RateLimiter {

	private static final int CLEANUP_THRESHOLD = 10_000;

	private final int limit;
	private final long windowMillis;
	private final Map<String, Deque<Long>> events = new ConcurrentHashMap<>();

	public RateLimiter(int limit, Duration window) {
		this.limit = limit;
		this.windowMillis = window.toMillis();
	}

	/** True when the key has already reached the limit. Does not count an event. */
	public boolean isLimited(String key) {
		long now = System.currentTimeMillis();
		Deque<Long> times = events.get(key);
		if (times == null) {
			return false;
		}
		synchronized (times) {
			prune(times, now);
			return times.size() >= limit;
		}
	}

	public void record(String key) {
		long now = System.currentTimeMillis();
		if (events.size() > CLEANUP_THRESHOLD) {
			events.entrySet().removeIf(e -> {
				synchronized (e.getValue()) {
					prune(e.getValue(), now);
					return e.getValue().isEmpty();
				}
			});
		}
		Deque<Long> times = events.computeIfAbsent(key, k -> new ArrayDeque<>());
		synchronized (times) {
			prune(times, now);
			times.addLast(now);
		}
	}

	/** Counts an event and reports whether it went over the limit. */
	public boolean tryAcquire(String key) {
		if (isLimited(key)) {
			return false;
		}
		record(key);
		return true;
	}

	public void reset(String key) {
		events.remove(key);
	}

	public void resetAll() {
		events.clear();
	}

	private void prune(Deque<Long> times, long now) {
		while (!times.isEmpty() && times.peekFirst() <= now - windowMillis) {
			times.pollFirst();
		}
	}
}
