package com.wjnocal.novelreader.online;

import com.wjnocal.novelreader.online.SourceAvailability.Status;

import org.junit.Test;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.concurrent.CancellationException;

import javax.net.ssl.SSLHandshakeException;

import static com.wjnocal.novelreader.online.SourceAvailability.Check.*;
import static com.wjnocal.novelreader.online.SourceAvailability.*;
import static org.junit.Assert.*;

public final class SourceAvailabilityTest {
    @Test public void threeFailuresExpireAndARealSuccessResets() {
        Status fresh = new Status(0, 0);
        assertFalse(fresh.available());
        assertEquals(Long.MAX_VALUE, fresh.expiresAt());
        Status twice = fresh.after(FAILED, 1, 2).after(FAILED, 3, 4);
        assertFalse(twice.unavailable());
        Status down = twice.after(FAILED, 5, 6);
        assertTrue(down.unavailable());
        assertEquals(3, down.after(FAILED, 7, 8).failures);
        assertEquals(6 + EXPIRY, down.expiresAt());
        assertTrue(down.at(6 + EXPIRY - 1).unavailable());
        assertEquals(Long.MAX_VALUE, down.at(6 + EXPIRY).expiresAt());
        assertEquals(0, down.at(6 + EXPIRY).lastChecked);
        assertEquals(0, down.at(5).lastChecked);
        Status up = down.after(SUCCESS, 7, 8);
        assertTrue(up.available());
        assertEquals(1, up.after(FAILED, 9, 10).failures);
    }

    @Test public void concurrentAndInconclusiveOutcomesCannotAccumulate() {
        Status once = new Status(1, 8);
        assertSame(once, once.after(FAILED, 7, 9));
        assertSame(once, once.after(OFFLINE, 9, 10));
        assertSame(once, once.after(RESTRICTED, 7, 12));
        assertSame(once, once.after(UNKNOWN, 13, 14));
        Status recovered = once.after(SUCCESS, 10, 15);
        assertSame(recovered, recovered.after(FAILED, 11, 16));
    }

    @Test public void restrictionsAreNotSuccessAndBreakAConnectionFailureStreak() {
        for (SourceAvailability.Check reason : new SourceAvailability.Check[]{RESTRICTED, RATE_LIMITED, VERIFICATION}) {
            Status limited = new Status(3, 5).after(reason, 6, 7);
            assertEquals(reason, limited.result);
            assertFalse(limited.available());
            assertFalse(limited.unavailable());
            assertEquals(0, limited.failures);
            assertEquals(1, limited.after(FAILED, 8, 9).failures);
            assertTrue(limited.after(SUCCESS, 10, 11).available());
            assertEquals(UNKNOWN, limited.at(7 + EXPIRY).result);
        }
    }

    @Test public void networkErrorsCountButCancelParsingAndLocalErrorsDoNot() {
        assertEquals(FAILED, failure(new IOException("fallback", new SSLHandshakeException("TLS"))));
        assertEquals(FAILED, failure(new SocketTimeoutException()));
        assertEquals(FAILED, failure(new InterruptedIOException("timeout")));
        assertEquals(FAILED, failure(new UnknownHostException()));
        assertEquals(FAILED, failure(new ConnectException()));
        assertEquals(UNKNOWN, failure(new InterruptedIOException()));
        assertEquals(UNKNOWN, failure(new CancellationException().initCause(new ConnectException())));
        assertEquals(UNKNOWN, failure(new IOException("本地文件写入失败")));
        assertEquals(UNKNOWN, failure(new IllegalStateException("章节内容为空")));
    }

    @Test public void httpRejectionsAreNotOutages() {
        assertEquals(SUCCESS, response(200));
        assertEquals(FAILED, response(408));
        assertEquals(FAILED, failure(new OnlineHttpClient.HttpFailure(503, true, 1000, "")));
        for (int code : new int[]{401, 403}) assertEquals(RESTRICTED, response(code));
        assertEquals(RATE_LIMITED, response(429));
        assertEquals(VERIFICATION, failure(new IOException(new Verification())));
        for (int code : new int[]{302, 400, 404, 410, 451}) assertEquals(UNKNOWN, response(code));
    }
}
