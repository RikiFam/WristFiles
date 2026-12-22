package local.wristfiles;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;

abstract class Session extends Service {
    PowerManager.WakeLock power;
    @Override public IBinder onBind(Intent intent){return null;}
    void foreground(Class<?> screen,String message){
        String id="files";
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(id,"Передача файлов",NotificationManager.IMPORTANCE_LOW));
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,screen),
            PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n=new Notification.Builder(this,id).setSmallIcon(getApplicationInfo().icon)
            .setContentTitle("Файлы часов").setContentText(message).setOngoing(true).setContentIntent(open).build();
        startForeground(21,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        power=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"wristfiles:session");
        power.setReferenceCounted(false);
        power.acquire(60*60*1000L);
    }
    @Override public void onDestroy(){
        if(power!=null&&power.isHeld())power.release();
        super.onDestroy();
    }
}
