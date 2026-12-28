package org.sailinguk.racecam.telemetry;

import android.content.Context;
import android.test.AndroidTestCase;

/** Run only in a disposable instrumentation target, never a live telemetry installation. */
public final class AssignmentIsolationTest extends AndroidTestCase {
    public void testAssignmentIsolation() throws Exception {
        Context context=getContext();
        assertTrue("Dedicated test package required",
            context.getPackageName().equals("org.sailinguk.racecam.telemetryregression"));
        context.deleteDatabase("racecam-outbox-v1.db");
        EventOutbox a=new EventOutbox(context,"club","raceA","device");
        EventOutbox b=new EventOutbox(context,"club","raceB","device");
        EventOutbox c=new EventOutbox(context,"other","raceA","device");
        EventOutbox d=new EventOutbox(context,"club","raceA","other");
        String topic="sailinguk/v1/clubs/club/races/raceA/devices/device/events";
        try{
            long id=a.enqueue("session:1",topic,new byte[]{1});
            assertEquals(id,a.enqueue("session:1",topic,new byte[]{1}));
            assertEquals(1L,a.count());
            assertEquals(0L,b.count());assertEquals(0L,c.count());assertEquals(0L,d.count());
            assertTrue(b.pending(1).isEmpty());assertTrue(c.pending(1).isEmpty());assertTrue(d.pending(1).isEmpty());
            EventOutbox.Event event=a.pending(1).get(0);
            try{b.enqueue("session:2",topic,new byte[]{2});fail("Cross-race enqueue accepted");}
            catch(SecurityException expected){}
            try{b.acknowledge(event);fail("Cross-race acknowledgement accepted");}
            catch(IllegalArgumentException expected){}
            assertEquals(1L,a.count());
            a.close();
            assertEquals(id,a.pending(1).get(0).id);
            assertTrue(a.acknowledge(event));assertEquals(0L,a.count());
        }finally{a.close();b.close();c.close();d.close();context.deleteDatabase("racecam-outbox-v1.db");}
    }
}
