package org.sailinguk.racecam.telemetry;

import android.test.AndroidTestCase;
import org.sailinguk.racecam.security.ProvisioningStore;

/** Synthetic records only; isolated test application. */
public final class ProvisioningStorageTest extends AndroidTestCase {
    public void testVerifiedStorage() throws Exception {
        assertEquals("org.sailinguk.racecam.telemetryregression",getContext().getPackageName());
        final String record="synthetic-test-record-v1";
        ProvisioningStore.RecordVerifier verifier=value->{
            if(!record.equals(value))throw new SecurityException("Synthetic verification failure");
        };
        ProvisioningStore store=new ProvisioningStore(getContext());
        assertNull(store.loadVerified(verifier));
        try{
            try{store.save("invalid",verifier);fail("Invalid record accepted");}
            catch(SecurityException expected){}
            assertNull(store.loadVerified(verifier));
            store.save(record,verifier);
            store.save(record,verifier);
            ProvisioningStore reopened=new ProvisioningStore(getContext());
            assertEquals(record,reopened.loadVerified(verifier));
            try{reopened.loadVerified(value->{throw new SecurityException("Withdrawn");});fail("Unverified read");}
            catch(SecurityException expected){}
            try{store.save("replacement",value->{});fail("Replacement accepted");}
            catch(SecurityException expected){}
            try{store.clear("wrong");fail("Wrong record cleared");}
            catch(SecurityException expected){}
            assertEquals(record,reopened.loadVerified(verifier));
            store.clear(record);
            assertNull(reopened.loadVerified(verifier));
        }finally{
            String remaining=store.loadVerified(verifier);
            if(record.equals(remaining))store.clear(record);
        }
    }
}
