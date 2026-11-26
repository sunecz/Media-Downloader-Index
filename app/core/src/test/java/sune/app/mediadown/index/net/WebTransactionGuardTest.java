package sune.app.mediadown.index.net;

import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import sune.app.mediadown.index.net.Web.Request;

class WebTransactionGuardTest {

	@Test
	void requestInsideTransactionIsRejected() {
		Request request = Request.of(URI.create("https://web.test/a")).GET();
		TransactionSynchronizationManager.setActualTransactionActive(true);

		try {
			assertThrows(IllegalStateException.class, () -> Web.request(request));
			assertThrows(IllegalStateException.class, () -> Web.requestStream(request));
			assertThrows(IllegalStateException.class, () -> Web.peek(request));
		} finally {
			TransactionSynchronizationManager.setActualTransactionActive(false);
		}
	}
}
