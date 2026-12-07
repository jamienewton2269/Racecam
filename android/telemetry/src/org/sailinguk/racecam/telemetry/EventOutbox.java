package org.sailinguk.racecam.telemetry;

import android.content.Context;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;
import java.util.List;

/** Durable FIFO. Remove only after a matching successful broker acknowledgement. */
public final class EventOutbox extends SQLiteOpenHelper {
    public static final int MAX_EVENTS=86400, MAX_PAYLOAD_BYTES=4096;
    public EventOutbox(Context context){super(context.getApplicationContext(),"racecam-outbox-v1.db",null,1);}
    @Override public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE events (id INTEGER PRIMARY KEY AUTOINCREMENT, event_key TEXT NOT NULL UNIQUE, topic TEXT NOT NULL, payload BLOB NOT NULL)");
    }
    @Override public void onUpgrade(SQLiteDatabase db,int oldVersion,int newVersion){
        throw new IllegalStateException("Unsupported outbox migration");
    }
    public static final class Event {
        public final long id; public final String key,topic; private final byte[] payload;
        private Event(long id,String key,String topic,byte[] payload){this.id=id;this.key=key;this.topic=topic;this.payload=payload.clone();}
        public byte[] payload(){return payload.clone();}
    }
    /** Caller supplies stable session/sequence key and validated race event. */
    public long enqueue(String key,String topic,byte[] payload){
        if(key==null || !key.matches("[A-Za-z0-9._:-]{1,256}") || topic==null ||
            !topic.matches("sailinguk/v1/clubs/[A-Za-z0-9._-]{1,128}/races/[A-Za-z0-9._-]{1,128}/devices/[A-Za-z0-9._-]{1,128}/events") ||
            payload==null || payload.length==0 || payload.length>MAX_PAYLOAD_BYTES)
            throw new IllegalArgumentException("Invalid outbox event");
        byte[] data=payload.clone();
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{
            try(Cursor c=db.query("events",new String[]{"id","topic","payload"},"event_key=?",new String[]{key},null,null,null)){
                if(c.moveToFirst()){
                    if(!topic.equals(c.getString(1)) || !java.util.Arrays.equals(data,c.getBlob(2)))
                        throw new SecurityException("Conflicting event identity");
                    long id=c.getLong(0);db.setTransactionSuccessful();return id;
                }
            }
            if(android.database.DatabaseUtils.queryNumEntries(db,"events")>=MAX_EVENTS)
                throw new IllegalStateException("Telemetry outbox full; existing events retained");
            ContentValues v=new ContentValues();v.put("event_key",key);v.put("topic",topic);v.put("payload",data);
            long id=db.insertOrThrow("events",null,v);db.setTransactionSuccessful();return id;
        }finally{db.endTransaction();}
    }
    public List<Event> pending(int limit){
        if(limit<1 || limit>256)throw new IllegalArgumentException("Invalid batch size");
        List<Event> result=new ArrayList<>();
        try(Cursor c=getReadableDatabase().query("events",new String[]{"id","event_key","topic","payload"},null,null,null,null,"id ASC",Integer.toString(limit))){
            while(c.moveToNext())result.add(new Event(c.getLong(0),c.getString(1),c.getString(2),c.getBlob(3)));
        }
        return result;
    }
    public long count(){return android.database.DatabaseUtils.queryNumEntries(getReadableDatabase(),"events");}
    /** Publisher must correlate PUBACK to this exact event on its current connection. */
    public boolean acknowledge(Event event){
        if(event==null)throw new IllegalArgumentException("Missing event");
        return getWritableDatabase().delete("events","id=? AND event_key=?",new String[]{Long.toString(event.id),event.key})==1;
    }
}
