package local.wristfiles;

import android.*;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static local.wristfiles.Protocol.*;

public final class Watch extends Ui {
    String path="";
    TextView state,folder,info,toggle;
    int seen,request;
    boolean receiving=true;
    final ExecutorService worker=Executors.newSingleThreadExecutor();
    final Runnable monitor=new Runnable(){
        public void run(){
            Receiver r=Receiver.instance;
            if(r!=null){
                r.last=SystemClock.elapsedRealtime();
                state.setText(r.status);
                info.setText((r.btReady?"Bluetooth":"")+(r.btReady&&!r.ip.isEmpty()?"  ·  ":"")+(!r.ip.isEmpty()?"Wi-Fi":"")+
                        (r.ip.isEmpty()?"":"\n"+r.ip));
            }else{
                state.setText(receiving?"Запуск связи…":"Приём выключен");info.setText("");
            }
            if(seen!=Receiver.revision){
                seen=Receiver.revision;
                if(Receiver.recent!=null)path=Receiver.recent;
                refresh();
            }
            handler.postDelayed(this,800);
        }
    };
    public void onCreate(Bundle b){
        super.onCreate(b);setup(true);
        seen=Receiver.revision;
        path=getSharedPreferences("files",0).getString("dir","");
        LinearLayout head=line(true);head.setGravity(Gravity.CENTER_HORIZONTAL);
        head.setPadding(dp(13),dp(20),dp(13),dp(4));
        TextView title=strong("Файлы часов",16,INK);title.setGravity(Gravity.CENTER);
        head.addView(title);gap(head,4);
        title.setOnClickListener(v->selectPhone());
        state=strong("",12,MINT);state.setGravity(Gravity.CENTER);head.addView(state);
        info=label("",11,DIM);info.setGravity(Gravity.CENTER);head.addView(info);gap(head,6);
        folder=button("",false,this::up);folder.setMaxLines(2);head.addView(folder,box(-1,-2,0));
        list.addHeaderView(head,null,false);
        LinearLayout foot=line(true);foot.setGravity(Gravity.CENTER_HORIZONTAL);
        foot.setPadding(dp(18),dp(10),dp(18),dp(55));
        toggle=button("Выключить приём",false,()->{
            receiving=!receiving;
            if(receiving)start();else stopService(new Intent(this,Receiver.class));
            toggle.setText(receiving?"Выключить приём":"Включить приём");
        });
        foot.addView(toggle);list.addFooterView(foot,null,false);
        gap(foot,8);foot.addView(button("Выбрать телефон",false,this::selectPhone));
        list.setAdapter(rows);root.addView(list,box(-1,0,1));
        list.setOnGenericMotionListener((v,e)->{
            if(e.getAction()!=MotionEvent.ACTION_SCROLL||!e.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER))return false;
            list.scrollListBy((int)(-e.getAxisValue(MotionEvent.AXIS_SCROLL)*dp(44)));return true;
        });list.requestFocus();
        if(checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},1);
    }
    void start(){
        if(!Environment.isExternalStorageManager()){
            state.setText("Нужен доступ к файлам");return;
        }
        if(new Link(this).peer().isEmpty()){
            state.setText("Нажмите на заголовок");info.setText("Выберите телефон");return;
        }
        if(checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED)
            startForegroundService(new Intent(this,Receiver.class));
    }
    void selectPhone(){
        choosePeer(new Link(this),"Выберите телефон",()->{
            stopService(new Intent(this,Receiver.class));
            receiving=true;toggle.setText("Выключить приём");start();
            handler.removeCallbacks(monitor);handler.post(monitor);
        });
    }
    protected void onResume(){
        super.onResume();
        if(!Environment.isExternalStorageManager()){
            state.setText("Нужен доступ к файлам");folder.setText("Настройте через ПК");return;
        }
        if(receiving)start();refresh();
        if(!new Link(this).peer().isEmpty())handler.post(monitor);
    }
    protected void onPause(){handler.removeCallbacks(monitor);super.onPause();}
    protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
    void refresh(){
        String here=path;int stamp=++request;
        folder.setText(here.isEmpty()?"↻  Память часов":"↑  "+here.substring(here.lastIndexOf('/')+1));
        worker.execute(()->{
            try{
                List<Entry> files=new Storage(Environment.getExternalStorageDirectory()).list(here);
                runOnUiThread(()->{
                    if(stamp!=request)return;
                    items=files;rows.notifyDataSetChanged();list.setSelection(0);
                    if(files.isEmpty())folder.append("  ·  пусто");
                });
            }catch(IOException e){
                runOnUiThread(()->{
                    if(stamp==request&&!here.isEmpty()){
                        path="";getSharedPreferences("files",0).edit().remove("dir").apply();refresh();
                    }
                    else if(stamp==request)toast("Нет доступа к памяти");
                });
            }
        });
    }
    void up(){path=parent(path);refresh();}
    @Override public void onBackPressed(){if(path.isEmpty())super.onBackPressed();else up();}
    void choose(Entry e){
        String next=join(path,e.name);
        if(e.dir){path=next;refresh();return;}
        Uri uri=OpenFile.uri(next);
        Intent open=new Intent(Intent.ACTION_VIEW).setDataAndType(uri,getContentResolver().getType(uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        open.setClipData(ClipData.newRawUri(e.name,uri));
        try{startActivity(open);}catch(ActivityNotFoundException ex){toast("Нет приложения для этого формата");}
    }
}
