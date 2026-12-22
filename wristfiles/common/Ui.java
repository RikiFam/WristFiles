package local.wristfiles;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;
import static local.wristfiles.Protocol.*;

abstract class Ui extends Activity {
    static final int BG=0xff0c1118,CARD=0xff19232e,INK=0xfff3f6fa,DIM=0xffa3b4c6,
        MINT=0xff68e4c4,WARN=0xffff9a97,DEEP=0xff103d38;
    boolean round;
    LinearLayout root;
    ListView list;
    BaseAdapter rows;
    List<Entry> items=new ArrayList<>();
    final Set<Entry> selected=new LinkedHashSet<>();
    final Handler handler=new Handler(Looper.getMainLooper());
    final SimpleDateFormat date=new SimpleDateFormat("dd.MM.yy, HH:mm",Locale.getDefault());
    int dp(int d){return Math.round(getResources().getDisplayMetrics().density*d);}
    LinearLayout line(boolean vertical){
        LinearLayout l=new LinearLayout(this);
        l.setOrientation(vertical?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);return l;
    }
    LinearLayout.LayoutParams box(int w,int h,float weight){return new LinearLayout.LayoutParams(w,h,weight);}
    void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    void panel(View v,int color,int radius){
        GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(radius));
        v.setBackground(g);
    }
    TextView label(String t,int size,int color){
        TextView v=new TextView(this);v.setText(t);v.setTextSize(size);v.setTextColor(color);
        v.setGravity(Gravity.CENTER_VERTICAL);v.setIncludeFontPadding(false);return v;
    }
    TextView strong(String t,int size,int color){
        TextView v=label(t,size,color);v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return v;
    }
    TextView button(String t,boolean primary,Runnable action){
        TextView v=strong(t,round?13:15,primary?BG:MINT);v.setGravity(Gravity.CENTER);
        pad(v,round?8:14,round?8:12);v.setMinHeight(dp(round?36:46));
        GradientDrawable g=new GradientDrawable();g.setColor(primary?MINT:CARD);g.setCornerRadius(dp(24));
        v.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x40ffffff),g,null));
        v.setOnClickListener(x->action.run());v.setFocusable(true);return v;
    }
    void toast(String text){Toast.makeText(this,text,Toast.LENGTH_SHORT).show();}
    void gap(LinearLayout l,int n){l.addView(new Space(this),dp(n),dp(n));}
    void setup(boolean watch){
        round=watch;
        root=line(true);root.setBackgroundColor(watch?Color.BLACK:BG);root.setGravity(Gravity.TOP);
        setContentView(root);
        if(!watch)pad(root,18,10);
        if(!watch)root.setOnApplyWindowInsetsListener((v,i)->{
            Insets a=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(a.left+dp(18),a.top+dp(10),a.right+dp(18),a.bottom+dp(12));return i;
        });
        list=new ListView(this);list.setDivider(null);list.setVerticalScrollBarEnabled(!watch);
        list.setSelector(new ColorDrawable(0x2248e6bf));
        rows=new BaseAdapter(){
            public int getCount(){return items.size();}
            public Object getItem(int i){return items.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View old,ViewGroup parent){return row(items.get(i),old);}
        };
        list.setOnItemClickListener((a,b,i,id)->{
            int pos=i-list.getHeaderViewsCount();if(pos>=0&&pos<items.size())choose(items.get(pos));
        });
    }
    abstract void choose(Entry e);
    void choosePeer(Link link,String title,Runnable changed){
        if(checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
                !=android.content.pm.PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{android.Manifest.permission.BLUETOOTH_CONNECT},2);
            return;
        }
        try{
            ArrayList<android.bluetooth.BluetoothDevice> devices=new ArrayList<>(link.bluetooth().getBondedDevices());
            if(devices.isEmpty()){toast("Сначала выполните сопряжение в настройках Bluetooth");return;}
            String[] names=new String[devices.size()];
            for(int i=0;i<names.length;i++){
                android.bluetooth.BluetoothDevice device=devices.get(i);
                names[i]=(device.getName()==null?"Bluetooth":device.getName())+" · "+device.getAddress().substring(12);
            }
            new AlertDialog.Builder(this).setTitle(title).setItems(names,(d,i)->{
                link.choose(devices.get(i).getAddress());changed.run();
            }).setNegativeButton("Отмена",null).show();
        }catch(Exception e){toast(readable(e));}
    }
    static final class Badge extends View {
        private final Paint fill=new Paint(Paint.ANTI_ALIAS_FLAG);
        private String text;
        Badge(Context c){
            super(c);fill.setTextAlign(Paint.Align.CENTER);
            fill.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        }
        void bind(Entry entry,boolean active){
            text=entry.dir?null:active?"✓":extension(entry.name);
            invalidate();
        }
        @Override
        protected void onDraw(Canvas canvas){
            int saved=canvas.save();
            canvas.scale(getWidth()/44f,getHeight()/44f);
            if(text==null){
                fill.setColor(0xff3ab498);
                canvas.drawRoundRect(11,13,21,24,2.4f,2.4f,fill);
                canvas.drawRoundRect(11,16,33,30,2.4f,2.4f,fill);
                fill.setColor(MINT);canvas.drawRoundRect(11,19,33,31,2.4f,2.4f,fill);
            }else{
                boolean check=text.equals("✓");
                fill.setColor(check?BG:0xffbad4fa);fill.setTextSize(check?23:11);
                float width=fill.measureText(text);
                if(width>38)fill.setTextSize(fill.getTextSize()*38/width);
                canvas.drawText(text,22,22-(fill.ascent()+fill.descent())/2,fill);
            }
            canvas.restoreToCount(saved);
        }
    }
    static String extension(String name){
        int p=name.lastIndexOf('.');
        return p>0&&name.length()-p<=6?name.substring(p+1).toUpperCase(Locale.ROOT):"ФАЙЛ";
    }
    View row(Entry e,View old){
        LinearLayout l=(LinearLayout)old;
        if(l==null){
            l=line(false);pad(l,round?19:5,round?6:9);
            Badge mark=new Badge(this);mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            l.addView(mark,dp(round?32:44),dp(round?32:44));gap(l,round?7:12);
            LinearLayout col=line(true);
            TextView title=strong("",round?13:16,INK);
            title.setMaxLines(2);title.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(title,box(-1,-2,0));gap(col,3);
            col.addView(label("",round?11:13,DIM));
            l.addView(col,box(0,-2,1));
            if(!round)l.addView(label("",22,DIM),dp(21),dp(35));
        }
        boolean active=selected.contains(e);
        Badge badge=(Badge)l.getChildAt(0);badge.bind(e,active);
        panel(badge,active?MINT:e.dir?DEEP:0xff213247,round?11:15);
        LinearLayout col=(LinearLayout)l.getChildAt(2);
        ((TextView)col.getChildAt(0)).setText(e.name);
        ((TextView)col.getChildAt(2)).setText(e.dir?"Папка":size(e.size)+(round?"":"   ·   "+date.format(new Date(e.modified))));
        if(!round)((TextView)l.getChildAt(3)).setText(e.dir?"›":active?"":"○");
        l.setBackgroundColor(active?0x1868e4c4:0);return l;
    }
}
