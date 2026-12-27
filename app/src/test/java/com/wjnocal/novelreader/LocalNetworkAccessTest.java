package com.wjnocal.novelreader;

import static org.junit.Assert.*;
import org.junit.Test;

public class LocalNetworkAccessTest {
    @Test public void privateHostsAndExplicitLanNames() {
        for (String name : new String[]{"10.2.1.3","172.16.0.1","172.31.2.2","192.168.1.1",
                "169.254.2.2","Server.Local.","NAS","books.home.arpa","fd12::1","fe80::2"}) {
            assertTrue(name,LocalNetworkAccess.isLocalHost(name));
        }
    }
    @Test public void doesNotRequestAccessForPublicOrLoopbackHosts() {
        for (String name : new String[]{"localhost","::1","127.0.0.1","172.32.0.1","192.169.1.2",
                "10.public.example.org","books.local.example","demo.komga.org","2001:db8::1"}) {
            assertFalse(name,LocalNetworkAccess.isLocalHost(name));
        }
    }
}
