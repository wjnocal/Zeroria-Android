package com.wjnocal.novelreader.online;
import org.junit.Test;
import static org.junit.Assert.*;
public class DiscoveryFilterTest {
    @Test public void keepsRequestSnapshotAndLimitsLanguages() {
        DiscoveryFilter f=new DiscoveryFilter();
        f.choice[1]=2;
        f.choice[3]=3;
        DiscoveryFilter copy=f.copy();
        f.choice[3]=1;
        assertTrue(copy.parameters().contains("[]=en"));
        assertFalse(copy.parameters().contains("[]=zh"));
        assertTrue(copy.parameters().contains("[]=completed"));
    }
}
