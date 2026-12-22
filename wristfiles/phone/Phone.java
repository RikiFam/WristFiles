package local.wristfiles;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.*;
import android.net.*;
import android.os.*;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.util.Log;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static local.wristfiles.Protocol.*;

public final class Phone extends Ui {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final LinkedHashSet<Uri> queue=new LinkedHashSet<>();
    private final Map<Uri,String> labels=new HashMap<>();
    private Client client;
    private SharedPreferences prefs;
    private TextView status,pathText,space,empty,up,create,action,detail,mode,refresh,pick;
    private LinearLayout tray;
    private ProgressBar progress;
    private String path="";
    private boolean busy,sending,attached;
    private static final String[] MODES={"Авто","Wi-Fi","Bluetooth"};

    public void onCreate(Bundle b){
        super.onCreate(b);setup(false);
        client=new Client(this);
        prefs=getSharedPreferences("files",0);
        path=prefs.getString("path","");
        client.mode=prefs.getInt("mode",0);client.address=prefs.getString("ip","");
        layout();
        if(b!=null){
            ArrayList<Uri> saved=b.getParcelableArrayList("queue");
            if(saved!=null)for(Uri u:saved)add(u);
        }else share(getIntent());
        controls();
        if(checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},2);
        else browse(path);
    }
    public void onRequestPermissionsResult(int code,String[] perms,int[] result){super.onRequestPermissionsResult(code,perms,result);browse(path);}
    protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putParcelableArrayList("queue",new ArrayList<>(queue));}
    protected void onNewIntent(Intent i){
        super.onNewIntent(i);
        share(i);controls();
        if(!busy)browse(path);
    }
    protected void onDestroy(){
        if(client!=null)client.cancel();
        worker.shutdownNow();super.onDestroy();
    }
    void layout(){
        LinearLayout header=line(false);
        header.addView(strong("Файлы часов",26,INK),box(0,-2,1));
        mode=button(MODES[client.mode]+"  ▾",false,this::settings);header.addView(mode);
        root.addView(header);gap(root,8);
        LinearLayout panel=line(true);panel(panel,CARD,22);pad(panel,16,14);
        LinearLayout caption=line(false);
        caption.addView(strong("Память часов",16,INK),box(0,-2,1));
        space=label("",13,DIM);caption.addView(space);panel.addView(caption);gap(panel,7);
        status=label("Ищу часы…",14,MINT);status.setMaxLines(3);panel.addView(status);
        root.addView(panel);gap(root,10);
        LinearLayout nav=line(false);
        up=button("↑  Вверх",false,()->browse(parent(path)));nav.addView(up);gap(nav,7);
        create=button("+ Папка",false,this::mkdir);nav.addView(create);
        nav.addView(new Space(this),box(0,1,1));
        refresh=button("Обновить",false,()->browse(path));nav.addView(refresh);root.addView(nav);
        pathText=strong("",15,INK);pad(pathText,4,12);pathText.setMaxLines(2);pathText.setEllipsize(TextUtils.TruncateAt.START);
        pathText.setOnClickListener(v->{if(!busy)browse("");});
        root.addView(pathText);
        FrameLayout body=new FrameLayout(this);
        list.setAdapter(rows);body.addView(list);
        empty=label("",16,DIM);empty.setGravity(Gravity.CENTER);pad(empty,20,20);
        body.addView(empty);list.setEmptyView(empty);
        root.addView(body,box(-1,0,1));
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);root.addView(progress,box(-1,dp(9),0));gap(root,5);
        tray=line(false);
        detail=label("",14,INK);detail.setMaxLines(2);detail.setEllipsize(TextUtils.TruncateAt.END);
        detail.setOnClickListener(v->review());
        tray.addView(detail,box(0,-2,1));gap(tray,8);
        TextView clear=button("Сбросить",false,()->{selected.clear();queue.clear();labels.clear();controls();});
        tray.addView(clear);root.addView(tray);gap(root,7);
        LinearLayout bottom=line(false);
        pick=button("Выбрать файлы",false,this::pick);bottom.addView(pick);gap(bottom,8);
        action=button("",true,this::action);bottom.addView(action,box(0,-2,1));root.addView(bottom);
    }
    void enabled(View v,boolean yes){v.setEnabled(yes);v.setAlpha(yes?1:.42f);}
    void message(String s,boolean error){status.setText(s);status.setTextColor(error?WARN:MINT);}
    String location(){return path.isEmpty()?"Память часов":"Часы  /  "+path.replace("/","  /  ");}
    void controls(){
        boolean removing=!selected.isEmpty(),pending=!queue.isEmpty();
        pathText.setText(location());
        mode.setText(MODES[client.mode]+"  ▾");
        enabled(mode,!busy);enabled(refresh,!busy);enabled(up,!busy&&!path.isEmpty());
        enabled(create,!busy&&attached);enabled(list,!busy);enabled(pick,!busy&&!removing);
        progress.setVisibility(busy?View.VISIBLE:View.INVISIBLE);
        empty.setText(busy?"Связь с часами…":attached?"Здесь пока пусто":client.link.peer().isEmpty()
            ?"Выберите часы в меню «Авто»":"Откройте «Файлы часов»\nна часах и нажмите «Обновить»");
        tray.setVisibility(!busy&&(pending||removing)?View.VISIBLE:View.GONE);
        detail.setText(removing?"Выбрано на часах · "+selected.size():pending?"К отправке · "+queue.size()+"  ›\n"+
            labels.getOrDefault(queue.iterator().next(),"Список файлов"):"");
        pick.setText(pending?"+ Ещё":"Выбрать файлы");
        action.setText(busy?"Отменить":removing?"Удалить ("+selected.size()+")":pending?"Отправить сюда":"Отправить");
        panel(action,removing&&!busy?WARN:MINT,25);
        enabled(action,busy||attached&&(pending||removing));
        rows.notifyDataSetChanged();
    }
    private void settings(){
        LinearLayout options=line(true);pad(options,22,10);
        RadioGroup group=new RadioGroup(this);
        String[] names={"Авто · сначала Wi-Fi","Только Wi-Fi","Только Bluetooth"};
        for(int i=0;i<names.length;i++){
            RadioButton v=new RadioButton(this);v.setId(i+1);v.setText(names[i]);group.addView(v);
        }
        group.check(client.mode+1);options.addView(group);gap(options,10);
        options.addView(label("IP часов для Wi-Fi · необязательно",14,DIM));
        EditText ip=new EditText(this);ip.setSingleLine();ip.setHint("Автопоиск");ip.setText(client.address);options.addView(ip);
        options.addView(label("Подключите часы к общей сети или точке доступа телефона. IP указан на часах.",14,DIM));
        new AlertDialog.Builder(this).setTitle("Способ связи").setView(options).setNegativeButton("Отмена",null)
            .setNeutralButton("Выбрать часы",(d,w)->choosePeer(client.link,"Выберите сопряжённые часы",()->{
                client.address="";client.mode=Client.AUTO;
                prefs.edit().remove("ip").putInt("mode",Client.AUTO).apply();
                attached=false;items=new ArrayList<>();selected.clear();browse("");
            }))
            .setPositiveButton("Применить",(d,w)->{
                String addr=ip.getText().toString().trim();
                if(!addr.isEmpty()&&!InetAddresses.isNumericAddress(addr)){toast("Проверьте IP");return;}
                client.mode=group.getCheckedRadioButtonId()-1;
                client.address=addr;prefs.edit().putInt("mode",client.mode).putString("ip",addr).apply();browse(path);
            }).show();
    }
    void share(Intent i){
        if(!Intent.ACTION_SEND.equals(i.getAction())&&!Intent.ACTION_SEND_MULTIPLE.equals(i.getAction()))return;
        try{
            selected.clear();
            if(Intent.ACTION_SEND.equals(i.getAction()))add(i.getParcelableExtra(Intent.EXTRA_STREAM));
            else{
                ArrayList<Uri> list=i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if(list!=null)for(Uri u:list)add(u);
            }
            clip(i);
            if(queue.isEmpty())toast("Выберите файл для отправки");
        }catch(RuntimeException e){toast("Не удалось получить вложение");}
    }
    void clip(Intent i){
        ClipData c=i.getClipData();
        if(c!=null)for(int j=0;j<c.getItemCount();j++)add(c.getItemAt(j).getUri());
    }
    void add(Uri u){
        if(u==null||!"content".equals(u.getScheme())||!queue.add(u))return;
        worker.execute(()->{
            try(Cursor c=getContentResolver().query(u,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                if(c!=null&&c.moveToFirst()&&!c.isNull(0)){
                    String title=c.getString(0);
                    runOnUiThread(()->{if(queue.contains(u)){labels.put(u,title);controls();}});
                }
            }catch(RuntimeException ignored){} // Name is optional. Recheck access when sending.
        });
    }
    void review(){
        if(queue.isEmpty()||busy)return;
        ArrayList<Uri> batch=new ArrayList<>(queue);
        String[] names=new String[batch.size()];boolean[] keep=new boolean[batch.size()];
        for(int i=0;i<names.length;i++){names[i]=labels.getOrDefault(batch.get(i),"Файл "+(i+1));keep[i]=true;}
        new AlertDialog.Builder(this).setTitle("Что отправить на часы")
            .setMultiChoiceItems(names,keep,(d,i,v)->keep[i]=v)
            .setNegativeButton("Отмена",null).setPositiveButton("Готово",(d,w)->{
                for(int i=0;i<keep.length;i++)if(!keep[i]){queue.remove(batch.get(i));labels.remove(batch.get(i));}
                controls();
            }).show();
    }
    void pick(){
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
            .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true),3);
    }
    protected void onActivityResult(int code,int result,Intent i){
        super.onActivityResult(code,result,i);
        if(code==3&&result==RESULT_OK&&i!=null){clip(i);add(i.getData());controls();}
    }
    void choose(Entry e){
        if(busy)return;
        if(e.dir){browse(join(path,e.name));return;}
        if(!queue.isEmpty()){toast("Выберите папку или нажмите «Отправить сюда»");return;}
        if(!selected.remove(e))selected.add(e);controls();
    }
    private void mkdir(){
        EditText name=new EditText(this);name.setSingleLine();name.setHint("Название");
        LinearLayout content=line(true);pad(content,24,6);content.addView(name);
        new AlertDialog.Builder(this).setTitle("Новая папка на часах").setView(content)
            .setNegativeButton("Отмена",null).setPositiveButton("Создать",(d,w)->{
                String n=name.getText().toString().trim();
                if(n.isEmpty()){toast("Введите название");return;}
                run("Создаю папку…",join(path,n),()->{client.mkdir(path,n);return "Папка создана";});
            }).show();
    }
    private void action(){
        if(busy){client.cancel();message("Отмена…",false);return;}
        if(!selected.isEmpty()){
            String confirmedPath=path;
            ArrayList<Entry> batch=new ArrayList<>(selected);
            StringBuilder text=new StringBuilder(location()).append("\n\n");
            for(Entry e:batch)text.append(e.name).append("  ·  ").append(size(e.size)).append("\n");
            text.append("\nДействие нельзя отменить.");
            AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Удалить с часов?")
                .setMessage(text).setNegativeButton("Отмена",null)
                .setPositiveButton("Удалить ("+batch.size()+")",(d,w)->run("Удаляю…",confirmedPath,()->{
                    for(Entry e:batch){client.check();client.delete(confirmedPath,e);}
                    return "Удалено файлов — "+batch.size();
                })).show();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(WARN);
        }else if(!queue.isEmpty()){
            sending=true;
            startForegroundService(new Intent(this,Sending.class));
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            ArrayList<Uri> batch=new ArrayList<>(queue);
            run("Передача…",path,()->send(batch));
        }
    }
    String send(ArrayList<Uri> batch)throws Exception{
        int sent=0;String last="";
        for(Uri uri:batch){
            client.check();
            String name=null;long length=-1;
            ContentResolver cr=getContentResolver();
            try(Cursor c=cr.query(uri,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)){
                if(c!=null&&c.moveToFirst()){
                    int n=c.getColumnIndex(OpenableColumns.DISPLAY_NAME),s=c.getColumnIndex(OpenableColumns.SIZE);
                    if(n>=0)name=c.getString(n);if(s>=0&&!c.isNull(s))length=c.getLong(s);
                }
            }
            if(name==null||name.isEmpty())name="Файл "+System.currentTimeMillis();
            final String caption=(sent+1)+" / "+batch.size()+"   "+name;
            final long total=length;
            final long[] lastTick={0};
            runOnUiThread(()->message(caption,false));
            try(InputStream input=cr.openInputStream(uri)){
                if(input==null)throw new IOException("Не удалось открыть файл на телефоне");
                last=client.put(path,name,length,input,n->{
                    long now=SystemClock.elapsedRealtime();
                    if(now-lastTick[0]<150)return;
                    lastTick[0]=now;
                    String info=client.via+"  ·  "+size(n)+(total>0?" из "+size(total):"");
                    runOnUiThread(()->{
                        message(caption+"\n"+info,false);progress.setIndeterminate(total<=0);
                        if(total>0)progress.setProgress((int)(n*1000d/total));
                    });
                });
            }
            sent++;runOnUiThread(()->{queue.remove(uri);labels.remove(uri);});
        }
        return sent==1?"Сохранено — "+last:"Передано файлов — "+sent;
    }
    interface Job {String execute()throws Exception;}
    void browse(String target){run("Подключаюсь…",target,null);}
    void run(String hint,String target,Job job){
        if(busy)return;
        busy=true;client.cancelled=false;progress.setIndeterminate(true);
        message(hint,false);controls();
        worker.execute(()->{
            String result="";
            try{
                if(job!=null)result=job.execute();
                client.check();
                Client.Listing data=client.list(target);
                String via=client.via;
                String title=result.isEmpty()?via+"  ·  Объектов — "+data.entries.size():via+"  ·  "+result;
                runOnUiThread(()->{
                    path=target;attached=true;items=data.entries;selected.clear();
                    prefs.edit().putString("path",target).putString("ip",client.address).apply();
                    space.setText("Свободно "+size(data.space));message(title,false);
                    finishJob();if(job==null)list.setSelection(0);
                });
            }catch(Exception e){
                Log.w("WristFiles","Operation",e);
                String detail=client.cancelled?"Остановлено. Обновите список для проверки":
                    !result.isEmpty()?result+". Обновите список":e instanceof SecurityException?"Нет доступа. Выберите файл заново":readable(e);
                runOnUiThread(()->{
                    if(job!=null){attached=false;selected.clear();items=new ArrayList<>();}
                    message(detail,true);finishJob();
                });
            }finally{if(job!=null)stopService(new Intent(this,Sending.class));}
        });
    }
    void finishJob(){
        busy=false;sending=false;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);controls();
    }
    public void onBackPressed(){
        if(busy){if(sending)moveTaskToBack(true);else client.cancel();}
        else if(!selected.isEmpty()){selected.clear();controls();}
        else if(!path.isEmpty())browse(parent(path));
        else super.onBackPressed();
    }
}
