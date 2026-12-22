package local.wristfiles;

import android.content.Intent;

public final class Sending extends Session {
    @Override public void onCreate(){
        super.onCreate();foreground(Phone.class,"Отправка на часы");
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){return START_NOT_STICKY;}
}
