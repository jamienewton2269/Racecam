package org.sailinguk.racecam.demo;
import android.app.Activity;
import android.os.Bundle;
import android.graphics.*;
import android.view.*;
import android.widget.*;
public class DemoActivity extends Activity {
 int stage=0; LinearLayout root; final int navy=0xff0b1928, panel=0xff172c40, mint=0xff54d6a0;
 String[] titles={"Device commissioning","Race assignment","Starting sequence","Race underway","Primary connection lost","All connections lost","Connection restored","Race finished"};
 String[] descriptions={"Simulate scanning a race invitation and enrolling a device certificate.","Confirm Demo Yacht 01 and the assigned course.","Prepare for the simulated race start.","Six yachts are sailing the demonstration course.","Simulated failover to the secondary broker.","Simulated local buffering continues without a network.","Simulated buffered events uploaded without duplicates.","Review the simulated race and restart the demonstration."};
 public void onCreate(Bundle b){super.onCreate(b);if(b!=null)stage=b.getInt("stage");show();}
 protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putInt("stage",stage);}
 int dp(int n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
 void label(String s,int size,int color){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);t.setPadding(dp(8),dp(7),dp(8),dp(7));root.addView(t);}
 void button(String s,Runnable r){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setTextColor(Color.WHITE);b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff176b55));root.addView(b,new LinearLayout.LayoutParams(-1,dp(54)));b.setOnClickListener(v->r.run());}
 void show(){ScrollView sc=new ScrollView(this);sc.setFillViewport(true);sc.setBackgroundColor(navy);root=new LinearLayout(this);root.setOrientation(1);root.setPadding(dp(20),dp(42),dp(20),dp(32));sc.addView(root);setContentView(sc);
 label("◢ RaceCam  /  Sailing-UK.org",23,Color.WHITE);label("SIMULATION ONLY   •   "+(stage+1)+" / 8",14,0xffffc46b);label(titles[stage],28,Color.WHITE);label("Blundellsands Sailing Club • Club Series",14,0xffa5b8cb);label(descriptions[stage],17,Color.WHITE);
 label("Demo Yacht 01  •  Race 1",20,mint);
 if(stage>=2){root.addView(new Course(this),new LinearLayout.LayoutParams(-1,dp(210)));label(stage==2?"START IN  02:00  (simulated)":stage==7?"FINISHED  •  6 yachts":"5.8 kn     247°     GPS ±3 m",22,Color.WHITE);}
 label("Certificate: "+(stage==0?"Not enrolled":"Simulated valid"),16,mint);label("Telemetry: "+(stage<3?"Standby":stage==4?"Secondary broker":stage==5?"Offline • 120 queued":stage==6?"Primary • queue drained":stage==7?"Complete":"Primary broker"),17,stage==5?0xffffc46b:mint);label("Camera: "+(stage>=3&&stage<7?"Simulated active":"Standby"),16,Color.WHITE);
 button(stage==7?"Restart demonstration":"Next stage",()->{stage=(stage+1)%8;show();});if(stage>0)button("Previous stage",()->{stage--;show();});label("Offline demonstration. No live GPS, camera, certificates or network connections.",13,0xffa5b8cb);}
 class Course extends View {Paint p=new Paint(3);Course(android.content.Context c){super(c);}protected void onDraw(Canvas c){super.onDraw(c);float w=getWidth(),h=getHeight();c.drawColor(0xff234b5d);p.setColor(0xff8a9d80);Path land=new Path();land.moveTo(0,0);land.lineTo(w*.28f,0);land.lineTo(0,h*.6f);land.close();c.drawPath(land,p);p.setColor(0xffb8d4e4);p.setStrokeWidth(3);c.drawLine(w*.2f,h*.85f,w*.6f,h*.15f,p);c.drawLine(w*.6f,h*.15f,w*.85f,h*.8f,p);c.drawLine(w*.85f,h*.8f,w*.2f,h*.85f,p);p.setColor(0xffffb54a);for(float[] a:new float[][]{{.2f,.85f},{.6f,.15f},{.85f,.8f}})c.drawCircle(w*a[0],h*a[1],dp(5),p);for(int i=0;i<6;i++){float x=w*(.25f+i*.085f),y=h*(.72f-i*.065f);p.setColor(i==0?mint:Color.WHITE);Path boat=new Path();boat.moveTo(x,y-dp(9));boat.lineTo(x+dp(5),y+dp(7));boat.lineTo(x-dp(5),y+dp(7));boat.close();c.drawPath(boat,p);}}}
}