package com.stockpilot.shared;

import java.time.Duration;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The visitor's network address, for rate limits. {@code X-Forwarded-For} can't be used: anyone can
 * send their own, and the hosts' proxies only add to it. On the hosted site a request arrives
 * either through Netlify, which names the visitor in a header of its own, or straight at Render,
 * whose edge names whoever connected to it.
 *
 * <p>Someone calling Render directly can still fake Netlify's header, so the connecting address
 * (the "peer") has a second, larger allowance that no header can get around.
 */
@Component
public class ClientAddresses {

	static final String NETLIFY_VISITOR = "X-Nf-Client-Connection-Ip";

	static final String EDGE_PEER = "CF-Connecting-IP";

	static final int PEER_LIMIT = 600;

	private final boolean hosted;

	private final RateLimiter perPeer = new RateLimiter(PEER_LIMIT, Duration.ofMinutes(15));

	ClientAddresses(@Value("${app.hosted}") boolean hosted) {
		this.hosted = hosted;
	}

	/** Counts this request against the peer's allowance and returns the visitor's address. */
	public String of(HttpServletRequest request) {
		if (!hosted) {
			return request.getRemoteAddr();
		}
		String peer = peer(request);
		if (!perPeer.tryAcquire(peer)) {
			throw ApiException.tooManyRequests();
		}
		String visitor = request.getHeader(NETLIFY_VISITOR);
		return visitor == null || visitor.isBlank() || visitor.length() > 45 ? peer : visitor;
	}

	/** Whoever connected to the host's edge: the visitor, or Netlify on behalf of many visitors. */
	public String peer(HttpServletRequest request) {
		String peer = hosted ? request.getHeader(EDGE_PEER) : null;
		return peer == null || peer.isBlank() ? request.getRemoteAddr() : peer;
	}
}
