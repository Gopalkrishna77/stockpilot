package com.stockpilot.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ClientAddressesTest {

	static MockHttpServletRequest request(String peer, String netlifyVisitor) {
		var request = new MockHttpServletRequest();
		request.setRemoteAddr("10.0.0.1"); // what a faked X-Forwarded-For turns into
		if (peer != null) {
			request.addHeader(ClientAddresses.EDGE_PEER, peer);
		}
		if (netlifyVisitor != null) {
			request.addHeader(ClientAddresses.NETLIFY_VISITOR, netlifyVisitor);
		}
		return request;
	}

	@Test
	void hostedRequestsUseTheHostsOwnHeaders() {
		var addresses = new ClientAddresses(true);
		assertThat(addresses.of(request("198.51.100.7", null))).isEqualTo("198.51.100.7");
		assertThat(addresses.of(request("198.51.100.7", "203.0.113.9"))).isEqualTo("203.0.113.9");
	}

	@Test
	void elsewhereThoseHeadersAreIgnored() {
		assertThat(new ClientAddresses(false).of(request("198.51.100.7", "203.0.113.9"))).isEqualTo("10.0.0.1");
	}

	@Test
	void fakingVisitorsRunsIntoThePeerAllowance() {
		var addresses = new ClientAddresses(true);
		for (int i = 0; i < ClientAddresses.PEER_LIMIT; i++) {
			addresses.of(request("198.51.100.7", "203.0.113." + i));
		}
		assertThatThrownBy(() -> addresses.of(request("198.51.100.7", "203.0.113.250")))
			.isInstanceOf(ApiException.class);
		assertThat(addresses.of(request("198.51.100.8", null))).isEqualTo("198.51.100.8");
	}
}
